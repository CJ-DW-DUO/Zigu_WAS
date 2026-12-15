package com.zigu.ziguwas.domains.trade.service;

import com.zigu.ziguwas.config.Kst;
import com.zigu.ziguwas.domains.item.entity.Item;
import com.zigu.ziguwas.domains.block.repository.BlockRepository;
import com.zigu.ziguwas.domains.item.entity.ItemStatus;
import com.zigu.ziguwas.domains.item.entity.PostType;
import com.zigu.ziguwas.domains.item.repository.ItemRepository;
import jakarta.persistence.EntityNotFoundException;
import org.hibernate.Hibernate;
import com.zigu.ziguwas.domains.notification.entity.NotificationType;
import com.zigu.ziguwas.domains.notification.event.NotificationCreatedEvent;
import com.zigu.ziguwas.domains.trade.dto.request.TradeAppointmentReqDto;
import com.zigu.ziguwas.domains.trade.dto.request.TradeCancelReqDto;
import com.zigu.ziguwas.domains.trade.dto.request.TradeOfferReqDto;
import com.zigu.ziguwas.domains.trade.dto.request.TradeProposeReqDto;
import com.zigu.ziguwas.domains.trade.dto.response.BlockSource;
import com.zigu.ziguwas.domains.trade.dto.response.ItemBlockRangeResDto;
import com.zigu.ziguwas.domains.trade.entity.Trade;
import com.zigu.ziguwas.domains.trade.entity.TradeAction;
import com.zigu.ziguwas.domains.trade.entity.TradeCancelReason;
import com.zigu.ziguwas.domains.trade.entity.TradeStatus;
import com.zigu.ziguwas.domains.trade.event.TradeChangedEvent;
import com.zigu.ziguwas.domains.trade.repository.TradeRepository;
import com.zigu.ziguwas.domains.user.entity.User;
import com.zigu.ziguwas.domains.user.repository.UserRepository;
import com.zigu.ziguwas.exception.CustomException;
import com.zigu.ziguwas.exception.ErrorCode;
import com.zigu.ziguwas.security.CustomUserDetails;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

@Service
@RequiredArgsConstructor
public class TradeService {

    // 캘린더 조회 시 from/to를 안 주면 오늘부터 이 기간만큼 기본으로 펼쳐서 보여준다.
    private static final int DEFAULT_BLOCK_RANGE_WINDOW_DAYS = 90;
    private static final int MAX_BLOCK_RANGE_DAYS = 366; // 대여 불가 기간 조회의 최대 길이

    // 약속 장소·취소 사유 직접 입력의 최대 길이 (칸 길이와 같다)
    private static final int MAX_PLACE_LENGTH = 100;
    private static final int MAX_REASON_DETAIL_LENGTH = 100;

    // 알림 문구의 날짜·시각 표기 (한국 시간)
    private static final DateTimeFormatter DATE_FORMAT = DateTimeFormatter.ofPattern("M월 d일", Locale.KOREAN);
    private static final DateTimeFormatter APPOINTMENT_FORMAT = DateTimeFormatter.ofPattern("M월 d일(E) a h:mm", Locale.KOREAN);

    private final TradeRepository tradeRepository;
    private final UserRepository userRepository;
    private final ItemRepository itemRepository;

    private final BlockRepository blockRepository;

    private final ItemBlockService itemBlockService;

    // 거래 상태 변경 시 알림 이벤트를 발행하기 위한 퍼블리셔
    private final ApplicationEventPublisher eventPublisher;


    /**
     * 사용자 불러오기
     *
     * @param email 사용자 이메일
     * @return 사용자 엔티티
     */
    private User getCurrentUser(String email){
        return userRepository.findByEmail(email).orElseThrow(
                () -> new CustomException(ErrorCode.USER_NOT_FOUND)
        );
    }

    /**
     * 상태를 바꾸기 위한 거래 불러오기 (행 잠금). 잠금 순서는 언제나 거래 → 물건.
     *
     * @param tradeId 거래ID
     * @return 거래 엔티티
     */
    private Trade getTradeForUpdate(Long tradeId){
        return tradeRepository.findByIdForUpdate(tradeId).orElseThrow(
                () -> new CustomException(ErrorCode.TRADE_NOT_FOUND)
        );
    }

    /**
     * 거래의 매물 불러오기 (소프트 딜리트된 아이템이면 DELETED_ITEM 반환)
     */
    private Item getTradeItem(Trade trade){
        Item item = trade.getItem();
        if(item == null){
            throw new CustomException(ErrorCode.DELETED_ITEM);
        }
        try {
            // LAZY 프록시라 여기서 읽어 와야 지워진 아이템이 드러난다
            Hibernate.initialize(item);
        } catch (EntityNotFoundException e) {
            throw new CustomException(ErrorCode.DELETED_ITEM);
        }
        return item;
    }


    /**
     * 대여 요청 서비스
     *
     * @param details 임차예정인 로그인 정보
     * @param dto 아이템ID, 매물 대여기간
     */
    @Transactional
    public Long tradeOffer(
            CustomUserDetails details,
            TradeOfferReqDto dto
    ){
        // 0. 대여 기간 검증 (역순·과거 날짜. null 은 컨트롤러 @Valid 에서 걸러짐. "오늘"은 KST 기준)
        if (dto.getStartDate().isAfter(dto.getEndDate())) {
            throw new CustomException(ErrorCode.INVALID_DATE_RANGE);
        }
        if (dto.getStartDate().isBefore(Kst.today())) {
            throw new CustomException(ErrorCode.TRADE_PAST_DATE);
        }

        // 1. 임차인 조회(로그인 정보 검증)
        User rentee = getCurrentUser(details.getUsername());

        // 2. 매물 조회
        Item item = itemRepository.findById(dto.getItemId()).orElseThrow(
                () -> new CustomException(ErrorCode.ITEM_NOT_FOUND)
        );

        // 2-1. 요청글(DEMAND)은 임대인이 제안하는 구조이므로 이 경로로는 요청할 수 없음
        if (item.getPostType() != PostType.SUPPLY) {
            throw new CustomException(ErrorCode.INVALID_POST_TYPE);
        }

        // 3. 임대인 조회
        User renter = item.getUser();


        // 4. 같은 대학이 아니면 거래 불가
        if(!rentee.getUniv().getUnivId().equals(renter.getUniv().getUnivId())){
            throw new CustomException(ErrorCode.DIFFERENT_UNIVERSITY_ACCESS);
        }


        // 5. 임대인이랑 임차인이 같으면 안됨
        if(rentee.getId().equals(renter.getId())){
            throw new CustomException(ErrorCode.SELF_TRADE_NOT_ALLOWED);
        }

        // 5-0. 어느 한쪽이라도 상대를 차단한 상태면 신청 불가
        if (blockRepository.existsBlockBetween(rentee.getId(), renter.getId())) {
            throw new CustomException(ErrorCode.BLOCKED_USER_TRADE);
        }

        // 신청만 해도 기간이 잠기므로, 두 사람이 같은 기간을 동시에 신청해 둘 다 저장되지 않게 아이템 행을 잠그고 검사한다.
        // 거래 행은 잠그지 않는다 (수락은 거래 → 아이템 순서로 잠가서, 여기서 거꾸로 잠그면 교착이 생긴다)
        itemRepository.findByIdForUpdate(item.getId())
                .orElseThrow(() -> new CustomException(ErrorCode.ITEM_NOT_FOUND));

        // 5-0-1. 같은 사용자가 같은 매물에 이미 요청 중(REQUESTED)이면 중복 신청 불가
        if (tradeRepository.existsByItemAndRenteeAndTradeStatusIn(item, rentee, List.of(TradeStatus.REQUESTED))) {
            throw new CustomException(ErrorCode.ACTIVE_TRADE_EXISTS);
        }

        // 5-1. 요청한 기간이 끝나지 않은 다른 거래(신청됨 포함)와 겹치면 신청 자체를 막음
        if (tradeRepository.existsOverlappingTrade(item, TradeStatus.ACTIVE, dto.getStartDate(), dto.getEndDate())) {
            throw new CustomException(ErrorCode.TRADE_PERIOD_CONFLICT);
        }

        // 5-2. 요청한 기간에 등록자가 직접 차단한 날짜/요일이 껴있으면 신청 자체를 막음
        if (itemBlockService.isPeriodBlockedByOwner(item, dto.getStartDate(), dto.getEndDate())) {
            throw new CustomException(ErrorCode.TRADE_PERIOD_CONFLICT);
        }

        // 6. 요청 전송, 거래 시작, 수락일은 요청 당시에 존재하지 않으므로 미기입
        Trade trade = Trade.builder()
                .item(item) // 매물 연결
                .renter(renter) // 임대인 연결
                .rentee(rentee) // 임차인 연결
                .tradeStdate(dto.getStartDate()) // 거래 시작 예정일 우선 기입
                .tradeEndate(dto.getEndDate()) // 거래 종료 예정일 우선 기입
                // 거래 기간 계산 (시작일, 종료일 모두 포함한 일수를 포함해야 하므로 +1를 해서 기간을 보정한다)
                .dayPerPrice(item.getDayPerPrice()) // 거래 시점의 하루 단가를 남긴다
                .period(ChronoUnit.DAYS.between(dto.getStartDate(), dto.getEndDate()) + 1)
                .tradeStatus(TradeStatus.REQUESTED) // 요청됨
                .tradeReqdate(Kst.today()) // 요청은 지금 보내는 것
                .build();

        // 7. 거래 요청 저장
        Trade saved = tradeRepository.save(trade);

        // 8. 임대인에게 대여 요청 알림 이벤트 발행
        eventPublisher.publishEvent(new NotificationCreatedEvent(
                renter.getId(),
                NotificationType.RENTAL_REQUEST,
                "새로운 대여 요청",
                rentee.getNickname() + "님이 " + item.getTitle() + " 대여를 요청했어요.",
                saved.getId().toString(),
                item.getId(),
                item.getTitle()
        ));

        // 9. 거래ID 반환
        return saved.getId();
    }

    /**
     * 요청글 대여 제안 서비스
     *
     * 공급자가 요청글(DEMAND)에 물건을 빌려주겠다고 제안한다.
     * 공급글과 달리 요청글 작성자가 임차인(rentee), 제안한 사용자가 임대인(renter)이 되며,
     * 대여 기간은 요청글에 적힌 희망 기간으로 확정된다.
     *
     * @param details 제안하는 공급자(임대인 예정자) 로그인 정보
     * @param dto 요청글 아이템ID
     * @return 거래ID
     */
    @Transactional
    public Long proposeToDemand(
            CustomUserDetails details,
            TradeProposeReqDto dto
    ){
        // 1. 제안자(임대인 예정자) 조회
        User renter = getCurrentUser(details.getUsername());

        // 2. 요청글 조회
        Item item = itemRepository.findById(dto.getItemId()).orElseThrow(
                () -> new CustomException(ErrorCode.ITEM_NOT_FOUND)
        );

        // 3. 요청글이 아니면 제안 불가
        if (item.getPostType() != PostType.DEMAND) {
            throw new CustomException(ErrorCode.INVALID_POST_TYPE);
        }

        // 4. 요청글 작성자(임차인 예정자) 조회
        User rentee = item.getUser();

        // 5. 같은 대학이 아니면 거래 불가
        if (!renter.getUniv().getUnivId().equals(rentee.getUniv().getUnivId())) {
            throw new CustomException(ErrorCode.DIFFERENT_UNIVERSITY_ACCESS);
        }

        // 6. 본인 요청글에는 제안 불가
        if (renter.getId().equals(rentee.getId())) {
            throw new CustomException(ErrorCode.SELF_PROPOSAL_NOT_ALLOWED);
        }

        // 7. 어느 한쪽이라도 상대를 차단한 상태면 제안 불가
        if (blockRepository.existsBlockBetween(renter.getId(), rentee.getId())) {
            throw new CustomException(ErrorCode.BLOCKED_USER_ACCESS);
        }

        // 8. 이미 매칭 완료된 요청글이면 제안 불가
        if (item.getItemStatus() != ItemStatus.REGISTERED) {
            throw new CustomException(ErrorCode.ITEM_ALREADY_RENTING);
        }

        // 9. 같은 공급자의 중복 제안 방지 (요청/진행 중인 거래가 이미 있는 경우)
        if (tradeRepository.existsByItemAndRenterAndTradeStatusIn(item, renter, TradeStatus.ACTIVE)) {
            throw new CustomException(ErrorCode.ACTIVE_TRADE_EXISTS);
        }

        // 10. 요청글의 희망 기간 확인 (기간이 없거나 이미 지난 요청글은 제안 불가)
        LocalDate startDate = item.getDesiredStartDate();
        LocalDate endDate = item.getDesiredEndDate();
        if (startDate == null || endDate == null || endDate.isBefore(Kst.today())) {
            throw new CustomException(ErrorCode.INVALID_DESIRED_PERIOD);
        }
        // 시작일이 지난 제안은 만들어도 수락할 수 없으므로 막는다 (수락 규칙과 같이 시작일 당일까지 허용)
        if (startDate.isBefore(Kst.today())) {
            throw new CustomException(ErrorCode.TRADE_PAST_DATE);
        }

        // 11. 제안 전송. 수락일은 제안 당시에 존재하지 않으므로 미기입
        Trade trade = Trade.builder()
                .item(item)
                .renter(renter)
                .rentee(rentee)
                .tradeStdate(startDate)
                .tradeEndate(endDate)
                .dayPerPrice(item.getDayPerPrice())
                .period(ChronoUnit.DAYS.between(startDate, endDate) + 1)
                .tradeStatus(TradeStatus.REQUESTED)
                .tradeReqdate(Kst.today())
                .proposedByRenter(true)
                .build();

        Trade saved = tradeRepository.save(trade);

        // 12. 요청글 작성자에게 대여 제안 알림 이벤트 발행
        eventPublisher.publishEvent(new NotificationCreatedEvent(
                rentee.getId(),
                NotificationType.RENTAL_REQUEST,
                "새로운 대여 제안",
                renter.getNickname() + "님이 " + item.getTitle() + " 요청에 물건을 빌려주겠다고 제안했어요.",
                saved.getId().toString(),
                item.getId(),
                item.getTitle()
        ));

        // 13. 거래ID 반환
        return saved.getId();
    }


    /**
     * 대여 제안 응답 서비스 -> 승인 혹은 거절
     *
     * @param details 임대인 로그인 정보
     * @param tradeId 거래ID
     * @param isApproved 대여 승인/거절 여부
     */
    @Transactional
    public void offerResponse(
            CustomUserDetails details,
            Long tradeId,
            boolean isApproved
    ){
        // 1. 응답자 조회
        User responder = getCurrentUser(details.getUsername());

        // 2. 거래 조회 (철회·자동 닫기와 동시에 처리되지 않도록 행 잠금)
        Trade trade = getTradeForUpdate(tradeId);
        requireParty(trade, responder.getId());

        // 3. 응답 권한자 일치 확인. 아래에서 아이템을 잠그기 전까지는 아이템을 읽지 않고 거래만으로 판단한다.
        // 공급글은 임대인이, 요청글은 요청글 작성자(임차인)가 제안에 응답한다.
        if(!responder.getId().equals(trade.getAuthor().getId())) {
            throw new CustomException(
                    trade.isProposedByRenter() ? ErrorCode.REQUESTER_NOT_MATCHED : ErrorCode.RENTER_NOT_MATCHED);
        }

        // 4. 거래 요청 상태 확인(대여 오류 방지)
        if(!trade.getTradeStatus().equals(TradeStatus.REQUESTED)) {
            throw new CustomException(ErrorCode.TRADE_STATUS_NOT_REQUESTED);
        }

        // 5. 매물 조회
        // 수락은 같은 아이템의 다른 수락과 겹치지 않도록 아이템 행을 잠그고 읽는다. 잠그기 전에 아이템을 한 번이라도
        // 읽으면 그 값이 그대로 남아 앞선 수락이 바꾼 상태를 못 본다(프록시에서 ID 만 꺼내는 것은 읽기가 아니다).
        Item item = isApproved
                ? itemRepository.findByIdForUpdate(trade.getItem().getId())
                        .orElseThrow(() -> new CustomException(ErrorCode.DELETED_ITEM))
                : getTradeItem(trade);
        boolean isDemand = item.getPostType() == PostType.DEMAND;

        // 7. 대여 승인 혹은 거절 분기
        if(isApproved){
            // 대여 승인

            // 요청글은 한 번 매칭되면 끝나므로, 이미 다른 제안이 수락(반납 완료 포함)된 요청글이면 수락 불가
            if (isDemand && item.getItemStatus() != ItemStatus.REGISTERED) {
                throw new CustomException(ErrorCode.ITEM_ALREADY_RENTING);
            }

            // 시작일이 지난 신청은 자동으로 닫히기 전이라도 수락할 수 없다 (상태·매칭 여부는 위에서 확인했으므로 날짜만 걸린다)
            if (!TradeAction.ACCEPT.isAllowedState(trade, Kst.today())) {
                throw new CustomException(ErrorCode.TRADE_REQUEST_EXPIRED);
            }

            // 7A - 1. 겹치는 기간이 이중 승인되지 않았는지 최종 검증.
            // 아이템 락을 얻은 뒤에 조회하므로 먼저 커밋된 다른 수락이 보인다. 다른 거래 행은 잠그지 않는다
            // (전달·취소 버튼은 거래 → 아이템 순서로 잠그므로, 여기서 거래 행까지 잠그면 교착이 생긴다)
            if (tradeRepository.existsOverlappingTrade(
                    item, TradeStatus.AGREED, trade.getTradeStdate(), trade.getTradeEndate())) {
                throw new CustomException(ErrorCode.TRADE_PERIOD_CONFLICT);
            }
            // 신청 이후 승인 사이에 등록자가 해당 기간을 차단했을 수도 있으므로 승인 시점에도 재검증
            if (itemBlockService.isPeriodBlockedByOwner(item, trade.getTradeStdate(), trade.getTradeEndate())) {
                throw new CustomException(ErrorCode.TRADE_PERIOD_CONFLICT);
            }

            // 7A - 2. 거래 상태 변경 (대여 시작/종료일은 신청 시점에 이미 확정되어 있으므로 유지)
            // 약속 카드의 장소는 게시글의 희망 장소로 미리 채운다
            trade.updateStatus(TradeStatus.ACCEPTED);
            trade.markAccepted(Kst.today());
            trade.updateAppointmentPlace(item.getTradeLocation());

            // 7A - 3. 요청글은 수락하는 순간 "매칭완료"로 바꿔 다른 제안을 막는다.
            // 공급글은 물건을 넘길 때(전달 완료) 대여중이 된다.
            if (isDemand) {
                item.updateItemStatus(ItemStatus.RENTING);
                itemRepository.save(item);
            }
        } else {
            // 대여 거절

            // 7B. 거래 상태 변경
            trade.updateStatus(TradeStatus.REJECTED);
        }

        // 8. 거래 변경 상태 저장
        tradeRepository.save(trade);

        // 9. 승인/거절 여부에 따라 요청자에게 보낼 알림 메시지 구성
        // 공급글은 요청한 임차인에게, 요청글은 제안한 임대인에게 보낸다.
        NotificationType notificationType = isApproved
                ? NotificationType.RENTAL_ACCEPT
                : NotificationType.RENTAL_REJECT;
        String title;
        String content;
        if (isDemand) {
            title = isApproved ? "대여 제안 수락" : "대여 제안 거절";
            content = isApproved
                    ? "제안한 " + item.getTitle() + " 요청이 수락됐어요. 채팅방에서 약속 시간을 정해 보세요."
                    : "제안한 " + item.getTitle() + " 요청이 거절되었습니다.";
        } else {
            title = isApproved ? "대여 요청 승인" : "대여 요청 거절";
            content = isApproved
                    ? "요청한 " + item.getTitle() + " 대여가 수락됐어요. 채팅방에서 약속 시간을 정해 보세요."
                    : "요청한 " + item.getTitle() + " 대여가 거절되었습니다.";
        }
        User notifyTarget = isDemand ? trade.getRenter() : trade.getRentee();

        // 10. 알림 이벤트 발행
        eventPublisher.publishEvent(new NotificationCreatedEvent(
                notifyTarget.getId(),
                notificationType,
                title,
                content,
                trade.getId().toString(),
                item.getId(),
                item.getTitle()
        ));

        publishTradeChanged(trade, isApproved ? TradeChangedEvent.Type.ACCEPTED : TradeChangedEvent.Type.REJECTED, responder.getId());
    }

    /**
     * 버튼을 누르기 전 공통 확인. 거래를 행 잠금으로 읽고, 당사자인지와 이 버튼을 누를 수 있는 역할인지 봅니다.
     * 상태 확인은 버튼마다 requireState 로 따로 합니다.
     */
    private Trade getTradeForAction(User user, Long tradeId, TradeAction action) {
        Trade trade = getTradeForUpdate(tradeId);
        requireParty(trade, user.getId());
        if (!action.isAllowedUser(trade, user.getId())) {
            throw new CustomException(ErrorCode.TRADE_ROLE_NOT_ALLOWED);
        }
        return trade;
    }

    // 당사자가 아니면 거래가 있는지도 알리지 않는다
    private void requireParty(Trade trade, Long userId) {
        if (!userId.equals(trade.getRenter().getId()) && !userId.equals(trade.getRentee().getId())) {
            throw new CustomException(ErrorCode.TRADE_NOT_FOUND);
        }
    }

    private void requireState(Trade trade, TradeAction action) {
        if (!action.isAllowedState(trade, Kst.today())) {
            throw new CustomException(ErrorCode.TRADE_STATUS_NOT_ALLOWED);
        }
    }

    private void publishTradeChanged(Trade trade, TradeChangedEvent.Type type, Long actorUserId) {
        eventPublisher.publishEvent(new TradeChangedEvent(trade.getId(), type, actorUserId));
    }

    private void notifyTrade(User receiver, NotificationType type, String title, String content, Trade trade, Item item) {
        eventPublisher.publishEvent(new NotificationCreatedEvent(
                receiver.getId(),
                type,
                title,
                content,
                trade.getId().toString(),
                item.getId(),
                item.getTitle()
        ));
    }

    /**
     * 신청 철회. 수락 전에 신청(제안)한 사람이 거둬들입니다.
     *
     * @param details 신청한 사람 로그인 정보
     * @param tradeId 거래ID
     */
    @Transactional
    public void withdraw(CustomUserDetails details, Long tradeId) {
        User user = getCurrentUser(details.getUsername());
        Trade trade = getTradeForAction(user, tradeId, TradeAction.WITHDRAW);
        requireState(trade, TradeAction.WITHDRAW);
        Item item = getTradeItem(trade);

        trade.cancel(user.getId(), null, null);
        tradeRepository.save(trade);

        notifyTrade(trade.getAuthor(), NotificationType.TRADE_CANCELED, "신청 철회",
                user.getNickname() + "님이 " + item.getTitle() + " 신청을 철회했어요.", trade, item);
        publishTradeChanged(trade, TradeChangedEvent.Type.WITHDRAWN, user.getId());
    }

    /**
     * 약속 확정·수정. 글쓴이가 약속 시각(필수)과 장소(선택)를 정합니다.
     *
     * @param details 글쓴이 로그인 정보
     * @param tradeId 거래ID
     * @param dto 약속 시각·장소
     */
    @Transactional
    public void setAppointment(CustomUserDetails details, Long tradeId, TradeAppointmentReqDto dto) {
        User user = getCurrentUser(details.getUsername());
        Trade trade = getTradeForAction(user, tradeId, TradeAction.SET_APPOINTMENT);
        requireState(trade, TradeAction.SET_APPOINTMENT);
        Item item = getTradeItem(trade);

        // 시각은 지금 이후여야 하고, 한국 날짜로 반납일을 넘길 수 없다
        OffsetDateTime appointmentAt = dto.getAppointmentAt();
        String place = dto.getAppointmentPlace();
        if (appointmentAt == null
                || !appointmentAt.isAfter(OffsetDateTime.now())
                || appointmentAt.atZoneSameInstant(Kst.ZONE).toLocalDate().isAfter(trade.getTradeEndate())
                || (place != null && place.length() > MAX_PLACE_LENGTH)) {
            throw new CustomException(ErrorCode.INVALID_APPOINTMENT);
        }

        boolean isChange = trade.getTradeStatus() == TradeStatus.SCHEDULED;
        // 다른 시각 칸처럼 UTC 로 저장한다
        trade.schedule(LocalDateTime.ofInstant(appointmentAt.toInstant(), ZoneOffset.UTC), place);
        tradeRepository.save(trade);

        String when = appointmentAt.atZoneSameInstant(Kst.ZONE).format(APPOINTMENT_FORMAT);
        notifyTrade(trade.getApplicant(), NotificationType.TRADE_APPOINTMENT,
                isChange ? "거래 약속 변경" : "거래 약속 확정",
                item.getTitle() + " 약속이 " + when + (isChange ? "로 바뀌었어요." : "로 정해졌어요."), trade, item);
        publishTradeChanged(trade,
                isChange ? TradeChangedEvent.Type.APPOINTMENT_CHANGED : TradeChangedEvent.Type.APPOINTMENT_SET,
                user.getId());
    }

    /**
     * 물건 전달 완료. 빌려주는 사람이 누르면 대여 중이 됩니다.
     *
     * @param details 빌려주는 사람 로그인 정보
     * @param tradeId 거래ID
     */
    @Transactional
    public void handOver(CustomUserDetails details, Long tradeId) {
        User user = getCurrentUser(details.getUsername());
        Trade trade = getTradeForAction(user, tradeId, TradeAction.HAND_OVER);
        requireState(trade, TradeAction.HAND_OVER);
        Item item = getTradeItem(trade);

        trade.handOver();
        itemRepository.save(item);
        tradeRepository.save(trade);

        notifyTrade(trade.getRentee(), NotificationType.TRADE_HANDED_OVER, "물건 전달 완료",
                item.getTitle() + "을(를) 전달받았어요. 반납일은 " + trade.getTradeEndate().format(DATE_FORMAT) + "이에요.",
                trade, item);
        publishTradeChanged(trade, TradeChangedEvent.Type.HANDED_OVER, user.getId());
    }

    /**
     * 사유 취소. 수락 후 물건 전달 전까지 양쪽 모두 누를 수 있습니다.
     *
     * @param details 거래 당사자 로그인 정보
     * @param tradeId 거래ID
     * @param dto 취소 사유 코드와 직접 입력 내용
     */
    @Transactional
    public void cancel(CustomUserDetails details, Long tradeId, TradeCancelReqDto dto) {
        User user = getCurrentUser(details.getUsername());
        Trade trade = getTradeForAction(user, tradeId, TradeAction.CANCEL);
        requireState(trade, TradeAction.CANCEL);
        Item item = getTradeItem(trade);

        TradeCancelReason reason = Arrays.stream(TradeCancelReason.values())
                .filter(value -> value.name().equals(dto.getReason()))
                .findFirst()
                .orElseThrow(() -> new CustomException(ErrorCode.INVALID_CANCEL_REASON));
        String detail = reason.isNeedsDetail() ? dto.getReasonDetail() : null;
        if (reason.isNeedsDetail() && (detail == null || detail.isBlank() || detail.length() > MAX_REASON_DETAIL_LENGTH)) {
            throw new CustomException(ErrorCode.INVALID_CANCEL_REASON);
        }

        trade.cancel(user.getId(), reason.name(), detail);
        releaseDemandItem(item);
        tradeRepository.save(trade);

        User counterpart = user.getId().equals(trade.getRenter().getId()) ? trade.getRentee() : trade.getRenter();
        notifyTrade(counterpart, NotificationType.TRADE_CANCELED, "거래 취소",
                user.getNickname() + "님이 " + item.getTitle() + " 거래를 취소했어요. 사유: " + reason.getLabel(),
                trade, item);
        publishTradeChanged(trade, TradeChangedEvent.Type.CANCELED, user.getId());
    }

    /**
     * 반납했어요. 빌린 사람이 누르면 연체 계산이 멈추고, 24시간 뒤 자동으로 반납 완료됩니다.
     * 두 번 눌러도 처음 한 번만 처리합니다.
     *
     * @param details 빌린 사람 로그인 정보
     * @param tradeId 거래ID
     */
    @Transactional
    public void reportReturn(CustomUserDetails details, Long tradeId) {
        User user = getCurrentUser(details.getUsername());
        Trade trade = getTradeForAction(user, tradeId, TradeAction.REPORT_RETURN);
        // 이미 신고된 거래는 알림을 다시 보내지 않고 그대로 성공 처리
        if (trade.getTradeStatus() == TradeStatus.IN_PROGRESS && trade.getReturnReportedAt() != null) {
            return;
        }
        requireState(trade, TradeAction.REPORT_RETURN);
        Item item = getTradeItem(trade);

        trade.reportReturn();
        tradeRepository.save(trade);

        notifyTrade(trade.getRenter(), NotificationType.RETURN_REQUEST, "반납 확인 요청",
                user.getNickname() + "님이 " + item.getTitle() + "을(를) 반납했대요. 받았다면 반납 확인을 눌러 주세요. "
                        + "24시간 뒤 자동으로 반납 완료돼요.",
                trade, item);
        publishTradeChanged(trade, TradeChangedEvent.Type.RETURN_REPORTED, user.getId());
    }

    /**
     * 아직 못 받았어요. 반납 신고를 지워 다시 대여 중(연체 계산 재개)으로 돌립니다.
     *
     * @param details 빌려주는 사람 로그인 정보
     * @param tradeId 거래ID
     */
    @Transactional
    public void disputeReturn(CustomUserDetails details, Long tradeId) {
        User user = getCurrentUser(details.getUsername());
        Trade trade = getTradeForAction(user, tradeId, TradeAction.DISPUTE_RETURN);
        requireState(trade, TradeAction.DISPUTE_RETURN);
        Item item = getTradeItem(trade);

        trade.disputeReturn();
        tradeRepository.save(trade);

        notifyTrade(trade.getRentee(), NotificationType.RETURN_OVERDUE_RENTEE, "반납 확인 안 됨",
                user.getNickname() + "님이 아직 " + item.getTitle() + "을(를) 받지 못했대요. 채팅으로 확인해 주세요.",
                trade, item);
        publishTradeChanged(trade, TradeChangedEvent.Type.RETURN_DISPUTED, user.getId());
    }

    /**
     * 반납 확인 서비스
     *
     * 임대인과 임차인이 한 대여에 대해서 상호로 반납여부를 확인한다.
     *
     * @param details 임대인 / 임차인 로그인 여부
     * @param tradeId 거래ID
     */
    @Transactional
    public void returnTradeCheck(
            CustomUserDetails details,
            Long tradeId
    ){
        // 1. 사용자 조회
        User user = getCurrentUser(details.getUsername());

        // 2. 거래조회 (자동 반납 완료와 동시에 처리되지 않도록 행 잠금)
        Trade trade = getTradeForUpdate(tradeId);
        requireParty(trade, user.getId());

        // 3. 매물 조회
        Item item = getTradeItem(trade);

        // 4. 임대인 일치 확인
        if(!user.getId().equals(trade.getRenter().getId())){
            throw new CustomException(ErrorCode.RENTER_NOT_MATCHED);
        }

        // 5. 거래 상태 확인 (아이템은 겹치지 않는 여러 예약을 동시에 가질 수 있으므로,
        // 아이템 전체 상태가 아니라 이 거래 자체가 진행 중인지로 반납 가능 여부를 판단한다)
        if(!trade.getTradeStatus().equals(TradeStatus.IN_PROGRESS)){
            throw new CustomException(ErrorCode.TRADE_STATUS_NOT_REQUESTED);
        }

        // 6. 반납 처리
        completeReturn(trade, item, user.getId());

        // 9. 임차인에게 반납 완료 알림 이벤트 발행
        eventPublisher.publishEvent(new NotificationCreatedEvent(
                trade.getRentee().getId(),
                NotificationType.RETURN_COMPLETE,
                "반납 처리 완료",
                item.getTitle() + "의 반납 처리가 완료되었습니다.",
                trade.getId().toString(),
                item.getId(),
                item.getTitle()
        ));
    }

    /**
     * 반납 처리 공통 로직. 반납 확인 버튼과 반납 신고 24시간 뒤 자동 완료가 같이 씁니다.
     *
     * @param trade 대여 중인 거래 (행 잠금으로 읽은 것)
     * @param item 거래의 매물
     * @param actorUserId 누른 사람. 자동 완료면 null
     */
    private void completeReturn(Trade trade, Item item, Long actorUserId) {
        // 이 아이템에 이번에 반납하는 거래 말고도 여전히 진행 중인 다른 예약이 있는지
        // (겹치지 않는 기간의 별도 승인 건) 상태를 바꾸기 전에 먼저 확인해둔다.
        // trade.updateStatus() 이후에 조회하면 flush 시점에 따라 자기 자신이 아직
        // IN_PROGRESS로 조회되어 오판할 수 있으므로, 반드시 상태 변경 전에 확인한다.
        boolean stillHasOtherActiveTrade = tradeRepository.existsByItemAndTradeStatusInAndIdNot(
                item, List.of(TradeStatus.IN_PROGRESS), trade.getId());

        // 상태변경
        trade.updateStatus(TradeStatus.RETURNED);
        if (stillHasOtherActiveTrade) {
            item.updateItemStatus(ItemStatus.RENTING);
        }

        // 변경 반영
        itemRepository.save(item);
        tradeRepository.save(trade);

        publishTradeChanged(trade, TradeChangedEvent.Type.RETURNED, actorUserId);
    }

    /**
     * 무응답 신청 닫기 (스케줄러용). 시작일이 지나도록 응답이 없는 신청을 거절됨으로 바꿉니다.
     *
     * 알림은 보내지 않습니다. 돌려받은 거래로 호출하는 쪽이 같은 트랜잭션 안에서 보냅니다.
     *
     * @param tradeId 거래ID
     * @param todayKst 한국 시간 기준 오늘
     * @return 이번에 바꾼 거래. 그 사이 상태가 바뀌어 대상이 아니면 빈 값
     */
    @Transactional
    public Optional<Trade> closeUnansweredRequest(Long tradeId, LocalDate todayKst) {
        Trade trade = getTradeForUpdate(tradeId);
        if (trade.getTradeStatus() != TradeStatus.REQUESTED || !trade.getTradeStdate().isBefore(todayKst)) {
            return Optional.empty();
        }

        trade.updateStatus(TradeStatus.REJECTED);
        tradeRepository.save(trade);

        publishTradeChanged(trade, TradeChangedEvent.Type.REJECTED, null);
        return Optional.of(trade);
    }

    /**
     * 전달 전 자동 종료 (스케줄러용). 반납일이 지나도록 물건 전달 완료가 없으면 거래 미진행으로 바꿉니다.
     *
     * 알림은 보내지 않습니다. 돌려받은 거래로 호출하는 쪽이 같은 트랜잭션 안에서 보냅니다.
     *
     * @param tradeId 거래ID
     * @param todayKst 한국 시간 기준 오늘
     * @return 이번에 바꾼 거래. 그 사이 상태가 바뀌어 대상이 아니면 빈 값
     */
    @Transactional
    public Optional<Trade> closeNotProceeded(Long tradeId, LocalDate todayKst) {
        Trade trade = getTradeForUpdate(tradeId);
        if (!TradeStatus.BEFORE_HANDOVER.contains(trade.getTradeStatus()) || !trade.getTradeEndate().isBefore(todayKst)) {
            return Optional.empty();
        }

        trade.updateStatus(TradeStatus.NOT_PROCEEDED);
        releaseDemandItem(trade.getItem());
        tradeRepository.save(trade);

        publishTradeChanged(trade, TradeChangedEvent.Type.NOT_PROCEEDED, null);
        return Optional.of(trade);
    }

    /**
     * 반납 신고 자동 완료 (스케줄러용). '반납했어요' 뒤 확인이 없는 거래를 반납 완료로 바꿉니다.
     *
     * 알림은 보내지 않습니다. 돌려받은 거래로 호출하는 쪽이 같은 트랜잭션 안에서 보냅니다.
     *
     * @param tradeId 거래ID
     * @param reportedUntil 이 시각(UTC)까지 신고된 거래만 완료한다. 보통 지금 - 24시간
     * @return 이번에 바꾼 거래. 그 사이 상태가 바뀌어 대상이 아니면 빈 값
     */
    @Transactional
    public Optional<Trade> completeReportedReturn(Long tradeId, LocalDateTime reportedUntil) {
        Trade trade = getTradeForUpdate(tradeId);
        if (trade.getTradeStatus() != TradeStatus.IN_PROGRESS
                || trade.getReturnReportedAt() == null
                || trade.getReturnReportedAt().isAfter(reportedUntil)) {
            return Optional.empty();
        }

        completeReturn(trade, trade.getItem(), null);
        return Optional.of(trade);
    }

    // 물건을 넘기기 전에 끝난 요청글 거래는 다시 "구하는 중"으로 돌려 다른 제안을 받을 수 있게 한다.
    // 빌려드려요 글은 수락해도 물건 상태를 바꾸지 않으므로 되돌릴 것이 없다.
    private void releaseDemandItem(Item item) {
        if (item.getPostType() == PostType.DEMAND) {
            item.updateItemStatus(ItemStatus.REGISTERED);
            itemRepository.save(item);
        }
    }

    /**
     * 특정 아이템의 대여 불가 기간 목록을 조회합니다.
     * 거래로 잠긴 기간(공급글은 신청됨부터, 요청글은 수락됨부터 대여 중까지) + 등록자가 지정한 차단(특정 날짜/반복 요일)을
     * 함께 반환합니다. 반복 요일 차단은 그 자체로는 캘린더에 표시할 수 없어 [from, to] 구간의
     * 실제 날짜들로 펼쳐서 내려줍니다.
     *
     * @param itemId 조회할 아이템 ID
     * @param univId 조회 요청자의 대학 ID (아이템 등록자와 같은 대학이어야 한다)
     * @param from   조회 시작일 (생략 시 오늘)
     * @param to     조회 종료일 (생략 시 from + 90일)
     * @return 대여 불가 기간 목록
     */
    @Transactional(readOnly = true)
    public ItemBlockRangeResDto getBlockRanges(Long itemId, Long univId, LocalDate from, LocalDate to) {
        Item item = itemRepository.findById(itemId)
                .orElseThrow(() -> new CustomException(ErrorCode.ITEM_NOT_FOUND));

        // 다른 대학 사용자는 아이템 ID 만으로 차단 기간을 조회할 수 없다 (상세조회와 같은 기준)
        if (!item.getUser().getUniv().getUnivId().equals(univId)) {
            throw new CustomException(ErrorCode.DIFFERENT_UNIVERSITY_ACCESS);
        }

        LocalDate rangeFrom = (from != null) ? from : Kst.today();
        LocalDate rangeTo = (to != null) ? to : rangeFrom.plusDays(DEFAULT_BLOCK_RANGE_WINDOW_DAYS);

        if (rangeTo.isBefore(rangeFrom)) {
            throw new CustomException(ErrorCode.INVALID_DATE_RANGE);
        }
        // 조회 기간은 최대 366일. 기간이 길면 요일 차단을 하루씩 펼치느라 서버가 오래 붙잡힌다.
        if (ChronoUnit.DAYS.between(rangeFrom, rangeTo) > MAX_BLOCK_RANGE_DAYS) {
            throw new CustomException(ErrorCode.DATE_RANGE_TOO_LONG);
        }

        // 공급글은 신청만 해도 기간이 잠기고, 요청글은 성사된 거래만 보여 준다
        List<TradeStatus> lockingStatuses = item.getPostType() == PostType.DEMAND ? TradeStatus.AGREED : TradeStatus.ACTIVE;

        // 조회 구간과 겹치는 거래만 DB 에서 가져온다
        List<Trade> activeTrades = tradeRepository.findOverlappingTrades(item, lockingStatuses, rangeFrom, rangeTo);

        List<ItemBlockRangeResDto.BlockRangeItem> blockRange = new ArrayList<>();

        activeTrades.forEach(trade -> blockRange.add(ItemBlockRangeResDto.BlockRangeItem.builder()
                        .startDate(trade.getTradeStdate())
                        .endDate(trade.getTradeEndate())
                        .source(BlockSource.RESERVATION)
                        .build()));

        blockRange.addAll(itemBlockService.getOwnerBlockedRanges(item, rangeFrom, rangeTo));

        return ItemBlockRangeResDto.builder().blockRange(blockRange).build();
    }
}

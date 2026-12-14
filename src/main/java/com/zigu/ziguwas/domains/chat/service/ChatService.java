package com.zigu.ziguwas.domains.chat.service;

import com.zigu.ziguwas.S3.S3Service;
import com.zigu.ziguwas.config.Kst;
import com.zigu.ziguwas.domains.block.repository.BlockRepository;
import com.zigu.ziguwas.domains.chat.dto.ChatSendInfoDto;
import com.zigu.ziguwas.domains.chat.dto.request.ChatMessageReqDto;
import com.zigu.ziguwas.domains.chat.dto.request.CreateChatRoomReqDto;
import com.zigu.ziguwas.domains.chat.dto.response.ChatImageUploadResDto;
import com.zigu.ziguwas.domains.chat.dto.response.ChatMessageDetailResDto;
import com.zigu.ziguwas.domains.chat.dto.response.ChatMessagePageResDto;
import com.zigu.ziguwas.domains.chat.dto.response.ChatRoomItemAndTradeInfoResDto;
import com.zigu.ziguwas.domains.chat.dto.response.ChatRoomPreviewResDto;
import com.zigu.ziguwas.domains.chat.entity.ChatMessage;
import com.zigu.ziguwas.domains.chat.entity.ChatParticipant;
import com.zigu.ziguwas.domains.chat.entity.ChatRoom;
import com.zigu.ziguwas.domains.chat.repository.ChatMessageRepository;
import com.zigu.ziguwas.domains.chat.repository.ChatParticipantRepository;
import com.zigu.ziguwas.domains.chat.repository.ChatRoomRepository;
import com.zigu.ziguwas.domains.item.entity.Item;
import com.zigu.ziguwas.domains.item.entity.ItemImage;
import com.zigu.ziguwas.domains.item.entity.PostType;
import com.zigu.ziguwas.domains.item.repository.ItemRepository;
import com.zigu.ziguwas.domains.notification.entity.NotificationType;
import com.zigu.ziguwas.domains.notification.event.NotificationCreatedEvent;
import com.zigu.ziguwas.domains.trade.entity.Trade;
import com.zigu.ziguwas.domains.trade.entity.TradeAction;
import com.zigu.ziguwas.domains.trade.entity.TradeCancelReason;
import com.zigu.ziguwas.domains.trade.entity.TradeStatus;
import com.zigu.ziguwas.domains.trade.repository.TradeRepository;
import com.zigu.ziguwas.domains.user.entity.User;
import com.zigu.ziguwas.domains.user.repository.UserRepository;
import com.zigu.ziguwas.exception.CustomException;
import com.zigu.ziguwas.exception.ErrorCode;
import com.zigu.ziguwas.security.CustomUserDetails;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Slice;
import org.springframework.data.domain.Sort;
import org.springframework.messaging.simp.SimpMessageSendingOperations;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

@Service
@RequiredArgsConstructor
public class ChatService {

    private final ChatRoomRepository chatRoomRepository;
    private final ChatMessageRepository chatMessageRepository;
    private final ChatParticipantRepository chatParticipantRepository;
    private final UserRepository userRepository;
    // 채팅/거래 등 도메인 서비스에서 알림 이벤트를 발행할 때 사용
    private final ApplicationEventPublisher eventPublisher;
    private final TradeRepository tradeRepository;
    private final ItemRepository itemRepository;
    private final BlockRepository blockRepository;

    private final SimpMessageSendingOperations messagingTemplate;
    private final S3Service s3Service;
    private final TransactionTemplate transactionTemplate;

    // 채팅방을 나간 적이 없는 참여자의 조회 하한선으로 사용하는 기준 시각.
    // 모든 메시지의 timestamp는 이 시각보다 뒤이므로, 하한선이 없는 경우와 동일하게 동작한다.
    // (하한선 유무에 따라 쿼리를 분기하지 않고 하나의 인덱스만 사용하기 위함)
    private static final LocalDateTime MESSAGE_EPOCH = LocalDateTime.of(1970, 1, 1, 0, 0);

    /**
     * 채팅방에 해당 유저가 존재하는지 확인하는 서비스
     *
     * 채팅방을 나간 사용자는 목록에서 해당 방이 숨겨진 상태이므로 참여자로 보지 않는다.
     *
     * @param room 채팅방
     * @param user 사용자
     */
    private void validateParticipant(ChatRoom room, User user) {
        if (!chatParticipantRepository.existsByChatRoomIdAndUserIdAndLeftAtIsNull(room.getId(), user.getId())) {
            // 채팅방에 해당 유저가 없거나 이미 나갔으므로 접근 제한
            throw new CustomException(ErrorCode.UNAUTHORIZED_ACCESS);
        }
    }

    /**
     * 채팅방 상대방과 차단 관계인지 검증하는 서비스
     *
     * 어느 한쪽이라도 상대를 차단한 상태라면(채팅방 생성 이후에 차단한 경우 포함)
     * 더 이상 메시지를 주고받을 수 없도록 제한한다.
     *
     * @param room 채팅방
     * @param sender 발신자
     */
    private void validateNotBlocked(ChatRoom room, User sender) {
        List<ChatParticipant> participants = chatParticipantRepository.findAllByChatRoomId(room.getId());
        for (ChatParticipant participant : participants) {
            if (participant.getUserId().equals(sender.getId())) {
                continue;
            }
            if (blockRepository.existsBlockBetween(sender.getId(), participant.getUserId())) {
                throw new CustomException(ErrorCode.BLOCKED_USER_ACCESS);
            }
        }
    }

    /**
     * 채팅방에 현재 참여중인(나가지 않은) 참여자 정보를 조회하는 서비스
     *
     * 참여자별 조회 하한선(visibleFrom)이 필요한 경우 {@link #validateParticipant} 대신 사용한다.
     *
     * @param chatRoomId 채팅방ID
     * @param userId 사용자ID
     * @return 참여자 엔티티
     */
    private ChatParticipant getActiveParticipant(String chatRoomId, Long userId) {
        ChatParticipant participant = chatParticipantRepository.findByChatRoomIdAndUserId(chatRoomId, userId)
                .orElseThrow(() -> new CustomException(ErrorCode.UNAUTHORIZED_ACCESS));

        if (participant.hasLeft()) {
            // 이미 나간 채팅방이므로 접근 제한
            throw new CustomException(ErrorCode.UNAUTHORIZED_ACCESS);
        }

        return participant;
    }

    /**
     * 참여자별 메시지 조회 하한선을 계산하는 서비스
     *
     * 나간 이력이 없다면 기준 시각을 반환하여 전체 대화 내역이 조회되도록 한다.
     *
     * @param participant 참여자
     * @return 이 시각 이후의 메시지만 조회 대상이 된다
     */
    private LocalDateTime resolveVisibleFrom(ChatParticipant participant) {
        // 나간 이력이 없을때 자바에서 최초 시각을 저장하는 MESSAGE_EPOCH을 반환하여 전체 대화 내역이 조회되도록 한다.
        return (participant.getVisibleFrom() != null) ? participant.getVisibleFrom() : MESSAGE_EPOCH;
    }

    /**
     * 두 사용자 사이에 끝나지 않은 거래(신청됨·수락됨·약속 확정·대여 중)가 있는지 확인하는 서비스
     *
     * 글 종류(공급글/요청글)에 따라 임대인·임차인 방향이 달라지므로 두 방향을 모두 확인한다.
     *
     * @param itemId 채팅방에 연결된 물품ID
     * @param userId 사용자ID
     * @param otherUserId 채팅방 상대방ID
     */
    private boolean hasActiveTrade(Long itemId, Long userId, Long otherUserId) {
        List<TradeStatus> activeStatuses = TradeStatus.ACTIVE;
        return tradeRepository.existsByItemIdAndRenterIdAndRenteeIdAndTradeStatusIn(itemId, userId, otherUserId, activeStatuses)
                || tradeRepository.existsByItemIdAndRenterIdAndRenteeIdAndTradeStatusIn(itemId, otherUserId, userId, activeStatuses);
    }

    /**
     * 물품의 대표 이미지 URL을 반환하는 서비스
     *
     * 대표 이미지가 없으면 첫 번째 이미지를, 이미지가 하나도 없으면 null을 반환한다.
     *
     * @param item 물품
     */
    private String resolveThumbnailUrl(Item item) {
        return item.getImageUrl().stream()
                .filter(ItemImage::isMainImageUrl)
                .findFirst()
                .or(() -> item.getImageUrl().stream().findFirst())
                .map(ItemImage::getImageUrl)
                .orElse(null);
    }

    /**
     * 참여중인 채팅방 조회 DTO
     *
     * @param customUserDetails 로그인 사용자 정보
     * @return 사용자가 참여중인 채팅방 미리보기 목록
     */
    public List<ChatRoomPreviewResDto> getChatroomsPreview(CustomUserDetails customUserDetails) {

        // 1. 사용자 조회
        User user = userRepository.findByEmail(customUserDetails.getUsername()).orElseThrow(
                () -> new CustomException(ErrorCode.USER_NOT_FOUND)
        );

        // 2. 사용자가 속한 채팅방 조회 (나간 채팅방은 목록에서 제외)
        List<ChatParticipant> participants = chatParticipantRepository.findAllByUserIdAndLeftAtIsNull(user.getId());

        // 3. 사용자가 속한 방 목록 조회
        List<ChatRoomPreviewResDto> dtos = new ArrayList<>();

        for (ChatParticipant chatParticipant : participants) {

            // 3-1. 채팅방 조회
//            ChatRoom room = chatParticipant.getChatRoom();
            ChatRoom room = chatRoomRepository.findById(
                    chatParticipant.getChatRoomId()
            ).orElseThrow(
                    () -> new CustomException(ErrorCode.CHATROOM_NOT_FOUND)
            );

            // 3-2. 상대 참여자 조회

            // 방 기준 모든 참여자 조회 (자기 자신 포함)
            List<ChatParticipant> participant = chatParticipantRepository.findAllByChatRoomId(room.getId());

            // 상대방 ID 초기화
            Long otherUserId = null;

            // 자기 자신이 아닌 참여자를 상대방으로 설정 (1:1 채팅이므로 상대방은 한명)
            // 만약 채팅방이 여러명으로 이뤄진다면 해당 부분은 수정 필요
            for(ChatParticipant p : participant) {
                if(!p.getUserId().equals(user.getId())) {
                    otherUserId = p.getUserId();
                }
            }

            // 만약 방에 상대방이 없다면(자기 자신만 있다면) 예외 처리
            if(otherUserId == null){
                throw new CustomException(ErrorCode.CHATMATE_NOT_FOUND);
            }

            // 3-3. 마지막으로 보낸 메시지 조회
            // 나갔다가 다시 활성화된 채팅방이라면 나가기 이전의 메시지는 미리보기에 노출하지 않는다.
            ChatMessage lastMessage = chatMessageRepository.findFirstByChatRoomIdAndTimestampAfterOrderByTimestampDesc(
                    chatParticipant.getChatRoomId(),
                    resolveVisibleFrom(chatParticipant)
            ).orElse(null);

            // 3-3-1. 보이는 메시지가 없고 끝나지 않은 거래(신청됨·수락됨·약속 확정·대여 중)도 없는 방은 목록에서 제외한다.
            // 대여 신청만 하고 대화는 없는 방은 상대방(물건 주인)이 먼저 연락할 수 있도록 목록에 남긴다.
            // 방 자체는 그대로여서 roomId 로의 진입·재생성(기존 방 재사용)은 영향받지 않는다.
            if (lastMessage == null && !hasActiveTrade(room.getItemId(), user.getId(), otherUserId)) {
                continue;
            }

            // 3-3-2. 상대방 이름(방이름) 조회
            // 문제가 지금 ChatParticipant에서는 탈퇴한 User가 존재하는데 그거 기반으로 userRepository에서 검색이 안되는 상황임.
            String roomName = userRepository.findById(otherUserId)
                    .map(User::getNickname)
                    .orElse("탈퇴한 사용자");

            // 3-3-3. 물품 정보 조회 (소프트 딜리트된 물품이면 제목·이미지는 null)
            Item item = itemRepository.findById(room.getItemId()).orElse(null);

            // 3-4. 마지막으로 대화한 시각 조회

            LocalDateTime lastSendTime = null;
            String lastMessageContent;

            if (lastMessage == null) {
                lastMessageContent = "대화 내역이 없습니다.";
            } else {
                lastSendTime = lastMessage.getTimestamp();
                lastMessageContent = (lastMessage.getImageUrl() != null && !lastMessage.getImageUrl().isEmpty())
                        ? "사진을 보냈습니다."
                        : lastMessage.getMessage();
            }

            // 3-5. dto에 담기
            dtos.add(ChatRoomPreviewResDto.builder()
                            .roomId(room.getId())
                            .roomName(roomName)
                            .lastMessage(lastMessageContent)
                            .lastMessageTimestamp(lastSendTime)
                            .lastMessageId(lastMessage != null ? lastMessage.getId() : null)
                            .lastSenderId(lastMessage != null ? lastMessage.getSenderId() : null)
                            .itemId(room.getItemId())
                            .receiverId(otherUserId)
                            .itemTitle(item != null ? item.getTitle() : null)
                            .itemImageUrl(item != null ? resolveThumbnailUrl(item) : null)
                            .build());
        }

        return dtos;
    }

    /**
     * 채팅방 상세조회
     *
     * 이전에 채팅방을 나간 적이 있다면, 나간 시각 이후의 메시지만 조회된다.
     *
     * @param customUserDetails 로그인정보
     * @param chatRoomId 채팅방ID
     * @param page 페이지
     * @param size 페이지 사이즈
     * @return 채팅정보
     */
    public ChatMessagePageResDto getChatroomDetail(CustomUserDetails customUserDetails, String chatRoomId, Integer page, Integer size) {

        // 1. 유저 확인
        User user = userRepository.findByEmail(customUserDetails.getUsername()).orElseThrow(
                () -> new CustomException(ErrorCode.USER_NOT_FOUND)
        );

        // 2. 채팅방의 존재여부 확인
        ChatRoom room = chatRoomRepository.findById(chatRoomId).orElseThrow(
                () -> new CustomException(ErrorCode.CHATROOM_NOT_FOUND)
        );

        // 3. 참가자 유효성 검증 (조회 하한선을 알아내기 위해 참여자 정보까지 함께 가져온다)
        ChatParticipant participant = getActiveParticipant(room.getId(), user.getId());

        // 4. 페이지 범위 설정하기
        Pageable pageable = PageRequest.of(page, size,
                Sort.by("timestamp").descending());

        // 5. 채팅방의 메시지 가져오기 (나가기 이전의 대화 내역은 제외)
        Slice<ChatMessage> messages = chatMessageRepository.findByChatRoomIdAndTimestampAfter(
                room.getId(),
                resolveVisibleFrom(participant),
                pageable
        );
        List<ChatMessageDetailResDto> dtos = new ArrayList<>();

        // 6. 메시지 dto에 붙이기
        for(ChatMessage cm : messages){
            dtos.add(ChatMessageDetailResDto.builder()
                            .chatRoomId(cm.getChatRoomId())
                            .senderId(cm.getSenderId())
                            .messageId(cm.getId())
                            // 보낸사람을 검색해서 그 사람의 닉네임을 붙이기
                            // 시스템 메시지는 보낸 사람이 없으므로 조회하지 않는다.
                            .senderName(cm.getSenderId() == null ? null : userRepository.findById(cm.getSenderId())
                                    .map(User::getNickname)
                                    .orElse("탈퇴한 사용자"))
                            .message(cm.getMessage())
                            .timestamp(cm.getTimestamp().toString())
                            .imageUrl(cm.getImageUrl())
                            .messageType(cm.getMessageType())
                            .tradeId(cm.getTradeId())
                    .build());
        }

        // 7. 다음 페이지 존재 여부와 함께 반환
        return ChatMessagePageResDto.builder()
                .content(dtos)
                .last(!messages.hasNext()) // 다음이 없다면 얘가 마지막페이지(슬라이스)
                .build();
    }


    /**
     * 채팅 이미지 업로드
     *
     * S3에 이미지를 업로드하고 URL만 반환한다. 실제 메시지 전송/저장은
     * 이 URL을 담아 별도의 STOMP SEND({@link ChatMessageReqDto#getImageUrl()})로 이어져야 한다.
     *
     * @param customUserDetails 로그인정보
     * @param chatRoomId 채팅방 ID
     * @param image 업로드할 이미지 파일
     * @return 업로드된 이미지 URL
     */
    public ChatImageUploadResDto uploadChatImage(CustomUserDetails customUserDetails, String chatRoomId, MultipartFile image) {

        // 1. 사용자 조회
        User user = userRepository.findByEmail(customUserDetails.getUsername()).orElseThrow(
                () -> new CustomException(ErrorCode.USER_NOT_FOUND)
        );

        // 2. 채팅방 존재 여부 확인
        ChatRoom chatRoom = chatRoomRepository.findById(chatRoomId).orElseThrow(
                () -> new CustomException(ErrorCode.CHATROOM_NOT_FOUND)
        );

        // 3. 참가자 유효성 검증
        validateParticipant(chatRoom, user);

        // 4. 파일 존재 여부 확인
        if (image == null || image.isEmpty()) {
            throw new CustomException(ErrorCode.FILE_UPLOAD_FAIL);
        }

        // 5. S3 업로드
        String imageUrl = s3Service.uploadSingleFile(image);

        return ChatImageUploadResDto.builder()
                .imageUrl(imageUrl)
                .build();
    }

    /**
     * 실시간 메시지 저장
     *
     * @param content 메시지
     * @param sender 발신자
     * @param chatRoom 채팅방
     * @param hasImage 이미지 포함 여부
     * @return 저장된 메시지 (ID와 저장 시각이 채워진 상태)
     */
    private ChatMessage saveMessage(String content, User sender, ChatRoom chatRoom, boolean hasImage, String clientMessageId) {

        // 발신자 조회, 채팅방 조회, 참여자 권한 검증은 호출부(branchMessage)에서 이미 수행되었다.

        // 1. 메시지인지 이미지인지 분기
        ChatMessage chatMessage = ChatMessage.builder()
                .chatRoomId(chatRoom.getId())
                .senderId(sender.getId())
                .message(hasImage ? null : content)
                .imageUrl(hasImage ? content : null)
                .timestamp(LocalDateTime.now())
                .clientMessageId(clientMessageId)
                .build();

        // 2. 채팅 저장
        return chatMessageRepository.save(chatMessage);
    }

    /**
     * 같은 채팅방의 참여자 중 발신자를 제외한 사용자에게 알림 이벤트를 발행합니다.
     *
     * 메시지 저장과 실시간 전송이 모두 끝난 뒤에 호출한다. 알림 발송이 늦어지더라도
     * 대화 자체는 이미 저장/전달된 상태여야 하기 때문이다.
     *
     * @param content 메시지 본문 또는 이미지 URL
     * @param sender 발신자
     * @param chatRoom 채팅방
     * @param hasImage 이미지 포함 여부
     * @param itemTitle 알림에 함께 저장할 매물명 스냅샷 (조회 실패 시 null)
     */
    private void notifyParticipants(String content, User sender, ChatRoom chatRoom, boolean hasImage, String itemTitle) {

        List<ChatParticipant> participants = chatParticipantRepository.findAllByChatRoomId(chatRoom.getId());
        for (ChatParticipant participant : participants) {
            if (participant.getUserId().equals(sender.getId())) {
                continue;
            }

            // 1. 수신자가 채팅방을 나간 상태라면 다시 활성화하여 목록에 노출시킨다.
            // 조회 하한선(visibleFrom)은 그대로 두므로 수신자에게는 이 메시지부터 보인다.
            if (participant.hasLeft()) {
                participant.rejoin();
                chatParticipantRepository.save(participant);
            }

            // 2. 실제 알림 저장은 NotificationEventListener가 AFTER_COMMIT 시점에 처리

            eventPublisher.publishEvent(new NotificationCreatedEvent(
                    participant.getUserId(),
                    NotificationType.CHAT,
                    "새 채팅 메시지",
                    (hasImage) ? sender.getNickname() + "님이 이미지를 전송했습니다."
                            : sender.getNickname() + "님: " + content,
                    chatRoom.getId(),
                    chatRoom.getItemId(),
                    itemTitle
            ));
        }
    }


    /**
     * 텍스트/이미지 메시지 분기 처리
     *
     * @param chatRoomId 채팅방 ID
     * @param dto 채팅메시지
     * @param email 발신자 이메일 (세션에서 추출된 값, 컨트롤러 책임)
     */
    public void branchMessage(
            String chatRoomId,
            ChatMessageReqDto dto,
            String email
    ){
        // 1. 메시지 유효성 검증
        if(!dto.validateMessage()){
            throw new CustomException(ErrorCode.INVALID_MESSAGE);
        }

        // 2. 유저 찾기
        User sender = userRepository.findByEmail(email)
                .orElseThrow(() -> new CustomException(ErrorCode.USER_NOT_FOUND));

        // 3. 채팅방 존재 여부 확인
        ChatRoom chatRoom = chatRoomRepository.findById(chatRoomId)
                .orElseThrow(() -> new CustomException(ErrorCode.CHATROOM_NOT_FOUND));

        // 4. 참여자 권한 검증
        // 나간 사용자가 보낸 메시지가 저장되기 전에 상대방 화면에 잠깐 노출되는 것을 막기 위해
        // 반드시 전송(convertAndSend)보다 앞에서 검증한다.
        validateParticipant(chatRoom, sender);

        // 4-1. 차단 관계 검증 (채팅방 생성 이후 어느 한쪽이 상대를 차단했다면 메시지 전송 불가)
        validateNotBlocked(chatRoom, sender);

        String content = dto.hasImage() ? dto.getImageUrl() : dto.getMessage();

        // 4-2. 같은 clientMessageId 로 이미 저장된 메시지면 재전송이다 (새로 저장하지 않고 처음 저장된 메시지를 다시 내려준다)
        String clientMessageId = dto.resolveClientMessageId();
        ChatMessage saved = (clientMessageId == null) ? null
                : chatMessageRepository.findByChatRoomIdAndSenderIdAndClientMessageId(chatRoomId, sender.getId(), clientMessageId)
                .orElse(null);
        boolean isResend = saved != null;

        // 5. 메시지 저장
        // 전송보다 저장이 먼저여야 한다. 전송을 먼저 하면 저장이 실패했을 때
        // 상대 화면에는 떴다가 새로고침하면 사라지는 유령 메시지가 남는다.
        if (!isResend) {
            try {
                saved = saveMessage(content, sender, chatRoom, dto.hasImage(), clientMessageId);
            } catch (DataIntegrityViolationException e) {
                // 위 조회와 저장 사이에 같은 clientMessageId 가 동시에 들어와 유니크 키가 막은 경우 — 먼저 저장된 메시지를 쓴다.
                saved = (clientMessageId == null) ? null
                        : chatMessageRepository.findByChatRoomIdAndSenderIdAndClientMessageId(chatRoomId, sender.getId(), clientMessageId)
                        .orElse(null);
                if (saved == null) {
                    throw e;
                }
                isResend = true;
            }
        }

        // 6. 메시지 전송
        // 저장된 ID와 시각을 함께 내려보내, 클라이언트가 목록 조회 결과와 비교해
        // 중복 표시를 걸러내고 서버 기준 시각으로 정렬할 수 있게 한다.
        messagingTemplate.convertAndSend("/sub/chat/room/" + chatRoomId,
                ChatSendInfoDto.builder()
                        .messageId(saved.getId())
                        .timestamp(saved.getTimestamp().toString())
                        .senderId(sender.getId())
                        .chatRoomId(chatRoomId)
                        .senderNickname(sender.getNickname())
                        .message(saved.getMessage())
                        .imageUrl(saved.getImageUrl())
                        .clientMessageId(clientMessageId)
                        .build()
        );

        // 재전송이면 이미 알림까지 나갔으므로 같은 알림을 다시 만들지 않는다.
        if (isResend) {
            return;
        }

        // 7. 알림 발행 (나갔던 수신자의 채팅방 재활성화 포함)
        // 매물명은 알림 목록/푸시 표시용 스냅샷이므로, 조회 실패(소프트 딜리트 등) 시에도 메시지 전송 자체는 막지 않는다.
        String itemTitle = itemRepository.findById(chatRoom.getItemId()).map(Item::getTitle).orElse(null);
        notifyParticipants(content, sender, chatRoom, dto.hasImage(), itemTitle);
    }

    /**
     * 1대1 채팅방 생성
     *
     * @param details 채팅 생성자 로그인정보
     * @param dto 채팅 대상자 및 물품 정보
     * @return 채팅방 ID
     */
    public String createChatRoom(CustomUserDetails details, CreateChatRoomReqDto dto) {

        // 1. 물품 조회
        Item item = itemRepository.findById(dto.getItemId()).orElseThrow(
                () -> new CustomException(ErrorCode.ITEM_NOT_FOUND)
        );

        // 채팅을 만드려고 하는 사람이 해당 게시글 작성자의 대학과 다르면 접근 제한
        if(!item.getUser().getUniv().getUnivId().equals(details.getUnivId())) {
            throw new CustomException(ErrorCode.DIFFERENT_UNIVERSITY_ACCESS);
        }

        // 2. 사용자 조회
        User sender = userRepository.findByEmail(details.getUsername())
                .orElseThrow(() -> new CustomException(ErrorCode.USER_NOT_FOUND));

        // ID 누락여부 확인
        if(dto.getReceiverId() == null) {
            throw new CustomException(ErrorCode.MISS_USER_ID);
        }

        // 대화 대상자 조회
        User receiver = userRepository.findById(dto.getReceiverId())
                .orElseThrow(() -> new CustomException(ErrorCode.USER_NOT_FOUND));

        // 대화 대상자는 게시글 작성자여야 하고, 본인과의 채팅방은 만들 수 없다.
        // (작성자의 대학은 위에서 로그인 사용자와 같음을 이미 확인했다.)
        if (!receiver.getId().equals(item.getUser().getId()) || receiver.getId().equals(sender.getId())) {
            throw new CustomException(ErrorCode.INVALID_CHAT_RECEIVER);
        }

        // 어느 한쪽이라도 상대를 차단한 상태라면 채팅방을 새로 만들거나 재사용할 수 없다.
        if (blockRepository.existsBlockBetween(sender.getId(), receiver.getId())) {
            throw new CustomException(ErrorCode.BLOCKED_USER_CHAT);
        }

        // 3. 이 물품에 이 사용자가 이미 만든 채팅방(나간 방 포함)이 있다면, 그냥 해당 ID를 반환
        Optional<ChatRoom> existingRoom = chatRoomRepository.findByItemIdAndRequesterId(item.getId(), sender.getId());

        if (existingRoom.isPresent()) {
            ChatRoom room = existingRoom.get();

            // 5-1. 이전에 나갔던 채팅방이라면 다시 활성화한다.
            // 조회 하한선(visibleFrom)은 유지하므로 나가기 이전의 대화 내역은 계속 보이지 않는다.
            chatParticipantRepository.findByChatRoomIdAndUserId(room.getId(), sender.getId())
                    .filter(ChatParticipant::hasLeft)
                    .ifPresent(participant -> {
                        participant.rejoin();
                        chatParticipantRepository.save(participant);
                    });

            // 5-2. 모두 나가서 폐쇄된 채팅방이었다면 폐쇄를 해제해 삭제 대상에서 제외한다.
            if (room.isClosed()) {
                room.reopen();
                chatRoomRepository.save(room);
            }

            return room.getId();
        }

        // 6. 채팅방 생성 (존재하는 채팅방이 없을 경우)
        // 방과 참여자 2명을 한 트랜잭션으로 저장한다. 따로 저장하면 방만 저장되고 참여자 저장이 실패했을 때
        // 참여자 없는 방이 남아, (물품, 요청자) 유니크 때문에 그 사람이 그 물품으로 영영 채팅을 못 만든다.
        ChatRoom chatRoom;
        try {
            chatRoom = transactionTemplate.execute(status -> {
                ChatRoom saved = chatRoomRepository.saveAndFlush(
                        ChatRoom.builder().itemId(item.getId()).requesterId(sender.getId()).build());

                // 7. 참여자 등록 (발신자, 수신자 모두 등록)
                // leftAt과 visibleFrom은 null로 두어 참여중 + 전체 대화 조회 가능 상태로 시작한다.
                chatParticipantRepository.save(ChatParticipant.builder().chatRoomId(saved.getId()).userId(sender.getId()).build());
                chatParticipantRepository.save(ChatParticipant.builder().chatRoomId(saved.getId()).userId(receiver.getId()).build());
                return saved;
            });
        } catch (DataIntegrityViolationException e) {
            // 같은 물품·같은 요청자의 방이 동시에 만들어졌다 — 유니크 키가 막았으니(우리 쪽은 전부 롤백) 먼저 만들어진 방을 쓴다.
            return chatRoomRepository.findByItemIdAndRequesterId(item.getId(), sender.getId())
                    .orElseThrow(() -> e)
                    .getId();
        }

        // 8. 채팅방 ID 반환
        return chatRoom.getId();
    }

    /**
     * 채팅방과 연결된 아이템 정보 및 거래 상태 조회
     *
     * @param customUserDetails 로그인 정보
     * @param chatRoomId 채팅방 ID
     * @return 채팅방 아이템 및 거래 정보 DTO
     */
    // 버튼 판정(TradeAction)이 거래의 매물을 지연 로딩으로 읽으므로 트랜잭션 안에서 조회한다.
    @Transactional(readOnly = true)
    public ChatRoomItemAndTradeInfoResDto getChatroomItemAndTradeInfo(CustomUserDetails customUserDetails, String chatRoomId) {

        // 1. 사용자 조회
        User user = userRepository.findByEmail(customUserDetails.getUsername()).orElseThrow(
                () -> new CustomException(ErrorCode.USER_NOT_FOUND)
        );

        // 2. 채팅방 조회
        ChatRoom chatRoom = chatRoomRepository.findById(chatRoomId).orElseThrow(
                () -> new CustomException(ErrorCode.CHATROOM_NOT_FOUND)
        );

        // 3. 참가자 유효성 검증
        validateParticipant(chatRoom, user);

        // 4. 채팅방과 연결된 아이템 조회 (소프트 딜리트된 아이템이면 DELETED_ITEM 반환)
        Item item = itemRepository.findById(chatRoom.getItemId()).orElseThrow(
                () -> new CustomException(ErrorCode.DELETED_ITEM)
        );

        // 5. 사용자 역할 판별
        // 게시글 작성자는 공급글이면 임대인(RENTER), 요청글이면 임차인(RENTEE)이고, 상대방은 그 반대이다.
        boolean isOwner = item.getUser().getId().equals(user.getId());
        boolean isRenter = isOwner != (item.getPostType() == PostType.DEMAND);

        // 6. 거래상태 조회 (아이템 + 채팅방의 두 참여자 기준)
        // Trade는 chatRoom과 직접 연결되지 않으므로, 채팅방의 아이템과 두 참여자 조합으로 거래를 조회한다.
        // 한 아이템에 여러 사용자와의 거래가 있을 수 있으므로 이 채팅방 상대와의 거래만, 그중 가장 최근 건을 사용한다.
        Long otherUserId = chatParticipantRepository.findAllByChatRoomId(chatRoomId).stream()
                .map(ChatParticipant::getUserId)
                .filter(participantId -> !participantId.equals(user.getId()))
                .findFirst()
                .orElse(null);

        Trade trade = null;
        if (otherUserId != null) {
            Long renterId = isRenter ? user.getId() : otherUserId;
            Long renteeId = isRenter ? otherUserId : user.getId();
            trade = tradeRepository
                    .findFirstByItemAndRenterIdAndRenteeIdOrderByIdDesc(item, renterId, renteeId)
                    .orElse(null);
        }

        String imageUrl = null;
        if (item.getImageUrl() != null && !item.getImageUrl().isEmpty()) {
            imageUrl = item.getImageUrl().get(0).getImageUrl();
        }

        // 7. 반환
        ChatRoomItemAndTradeInfoResDto.ChatRoomItemAndTradeInfoResDtoBuilder response = ChatRoomItemAndTradeInfoResDto.builder()
                .chatroomId(chatRoomId)
                .itemId(item.getId())
                .itemTitle(item.getTitle())
                .itemPrice(item.getDayPerPrice())
                .imageUrl(imageUrl)
                .postType(item.getPostType().name())
                .userRole(isRenter ? "RENTER" : "RENTEE")
                .tradeStatus((trade != null) ? trade.getTradeStatus().toString() : "NO_TRADE")
                .myActions(List.of());

        // 8. 거래가 있으면 약속 카드 내용 채우기
        if (trade != null) {
            LocalDate today = Kst.today();
            response.tradeId(trade.getId())
                    .tradeStartDate(trade.getTradeStdate())
                    .tradeEndDate(trade.getTradeEndate())
                    .appointmentAt(trade.getAppointmentAt())
                    .appointmentPlace(trade.getAppointmentPlace())
                    .handedOverAt(trade.getHandedOverAt())
                    .returnReportedAt(trade.getReturnReportedAt())
                    .overdue(trade.isOverdue(today))
                    .cancelReason(trade.getCancelReason())
                    .cancelReasonLabel(TradeCancelReason.labelOf(trade.getCancelReason()))
                    .cancelReasonDetail(trade.getCancelReasonDetail())
                    .canceledByMe(trade.getCanceledByUserId() == null ? null : trade.getCanceledByUserId().equals(user.getId()))
                    .isAuthor(trade.getAuthor().getId().equals(user.getId()))
                    .myActions(TradeAction.availableTo(trade, user.getId(), today).stream().map(Enum::name).toList());
        }

        return response.build();
    }

    /**
     * 채팅방 나가기
     *
     * 채팅방을 실제로 삭제하지 않고, 요청한 사용자의 참여 정보에 나간 시각만 기록하여
     * 해당 사용자의 목록에서만 숨긴다. 이후 상대방이 새 메시지를 보내면 채팅방이 다시
     * 활성화되며, 이때 나가기 이전의 대화 내역은 보이지 않는다.
     *
     * 단, 모든 참여자가 나간 채팅방은 아무도 메시지를 보낼 수 없어 사실상 버려진 방이므로
     * 폐쇄 시각을 기록해 둔다. 이 시각으로부터 보관기간이 지나면 배치가 메시지와 함께 삭제한다.
     * 즉시 삭제하지 않는 이유는, 마지막 한 명이 나가는 순간 그동안의 대화 내역이
     * 곧바로 사라지는 것을 막기 위함이다.
     *
     * @param customUserDetails 로그인정보
     * @param chatRoomId 채팅방ID
     */
    public void leaveChatRoom(CustomUserDetails customUserDetails, String chatRoomId) {

        // 1. 사용자 조회
        User user = userRepository.findByEmail(customUserDetails.getUsername()).orElseThrow(
                () -> new CustomException(ErrorCode.USER_NOT_FOUND)
        );

        // 2. 채팅방 존재 여부 확인
        ChatRoom chatRoom = chatRoomRepository.findById(chatRoomId).orElseThrow(
                () -> new CustomException(ErrorCode.CHATROOM_NOT_FOUND)
        );

        // 3. 참여자 조회 (해당 채팅방에 속하지 않은 사용자라면 접근 제한)
        ChatParticipant participant = chatParticipantRepository.findByChatRoomIdAndUserId(chatRoom.getId(), user.getId())
                .orElseThrow(() -> new CustomException(ErrorCode.UNAUTHORIZED_ACCESS));

        // 4. 이미 나간 채팅방인지 확인
        if (participant.hasLeft()) {
            throw new CustomException(ErrorCode.ALREADY_LEFT_CHATROOM);
        }

        // 5. 나간 시각 기록 (이 시각이 곧 다음 입장 시의 조회 하한선이 된다)
        participant.leave(LocalDateTime.now());
        chatParticipantRepository.save(participant);

        // 6. 남아있는 참여자가 있는지 확인
        boolean hasRemainingParticipant = chatParticipantRepository.findAllByChatRoomId(chatRoom.getId())
                .stream()
                .anyMatch(p -> !p.hasLeft());

        // 7. 마지막 참여자였다면 채팅방을 폐쇄 상태로 표시
        // 실제 삭제는 보관기간이 지난 뒤 ChatRoomRetentionScheduler가 처리한다.
        if (!hasRemainingParticipant) {
            chatRoom.close(LocalDateTime.now());
            chatRoomRepository.save(chatRoom);
        }
    }


}

package com.zigu.ziguwas.domains.trade.service;

import com.zigu.ziguwas.config.Kst;
import com.zigu.ziguwas.domains.block.repository.BlockRepository;
import com.zigu.ziguwas.domains.item.entity.Item;
import com.zigu.ziguwas.domains.item.entity.ItemStatus;
import com.zigu.ziguwas.domains.item.entity.PostType;
import com.zigu.ziguwas.domains.item.repository.ItemRepository;
import com.zigu.ziguwas.domains.notification.entity.NotificationType;
import com.zigu.ziguwas.domains.notification.event.NotificationCreatedEvent;
import com.zigu.ziguwas.domains.trade.dto.request.TradeAppointmentReqDto;
import com.zigu.ziguwas.domains.trade.dto.request.TradeCancelReqDto;
import com.zigu.ziguwas.domains.trade.entity.Trade;
import com.zigu.ziguwas.domains.trade.entity.TradeStatus;
import com.zigu.ziguwas.domains.trade.event.TradeChangedEvent;
import com.zigu.ziguwas.domains.trade.repository.TradeRepository;
import com.zigu.ziguwas.domains.user.entity.User;
import com.zigu.ziguwas.domains.user.repository.UserRepository;
import com.zigu.ziguwas.exception.CustomException;
import com.zigu.ziguwas.exception.ErrorCode;
import com.zigu.ziguwas.security.CustomUserDetails;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** 거래 버튼 API(수락~반납) 전이와 거절 조건 — 순수 단위 테스트(DB·Spring 없음). */
class TradeFlowActionTest {

    static final long RENTER_ID = 1L; // 빌려주는 사람 (공급글 글쓴이)
    static final long RENTEE_ID = 2L; // 빌리는 사람
    static final long STRANGER_ID = 3L;

    TradeRepository tradeRepository = mock(TradeRepository.class);
    UserRepository userRepository = mock(UserRepository.class);
    ItemRepository itemRepository = mock(ItemRepository.class);
    ApplicationEventPublisher eventPublisher = mock(ApplicationEventPublisher.class);
    TradeService service = new TradeService(tradeRepository, userRepository, itemRepository,
            mock(BlockRepository.class), mock(ItemBlockService.class), eventPublisher);

    User renter = user(RENTER_ID, "빌려주는이");
    User rentee = user(RENTEE_ID, "빌리는이");
    CustomUserDetails renterDetails = login(renter, "renter@x.ac.kr");
    CustomUserDetails renteeDetails = login(rentee, "rentee@x.ac.kr");
    CustomUserDetails strangerDetails = login(user(STRANGER_ID, "남"), "stranger@x.ac.kr");

    Item item;
    Trade trade;
    LocalDate today = Kst.today();

    @BeforeEach
    void setUp() {
        given(PostType.SUPPLY, TradeStatus.REQUESTED);
    }

    static User user(long id, String nickname) {
        User user = mock(User.class);
        when(user.getId()).thenReturn(id);
        when(user.getNickname()).thenReturn(nickname);
        return user;
    }

    private CustomUserDetails login(User user, String email) {
        CustomUserDetails details = mock(CustomUserDetails.class);
        when(details.getUsername()).thenReturn(email);
        when(userRepository.findByEmail(email)).thenReturn(Optional.of(user));
        return details;
    }

    /** 요청글 거래는 빌려주는 사람이 제안하고 빌리는 사람이 글쓴이다. */
    private void given(PostType postType, TradeStatus status) {
        boolean demand = postType == PostType.DEMAND;
        item = Item.builder().id(10L).title("우산").user(demand ? rentee : renter).postType(postType)
                .itemStatus(demand && status != TradeStatus.REQUESTED ? ItemStatus.RENTING : ItemStatus.REGISTERED)
                .tradeLocation("학생회관").build();
        trade = Trade.builder().id(100L).item(item).renter(renter).rentee(rentee).proposedByRenter(demand)
                .dayPerPrice(1000L).period(3L).tradeStatus(status)
                .tradeStdate(today.plusDays(1)).tradeEndate(today.plusDays(3)).tradeReqdate(today)
                .build();
        when(tradeRepository.findByIdForUpdate(100L)).thenReturn(Optional.of(trade));
        when(itemRepository.findByIdForUpdate(10L)).thenReturn(Optional.of(item));
    }

    private static TradeAppointmentReqDto appointment(OffsetDateTime at, String place) {
        TradeAppointmentReqDto dto = new TradeAppointmentReqDto();
        dto.setAppointmentAt(at);
        dto.setAppointmentPlace(place);
        return dto;
    }

    private static TradeCancelReqDto cancelReason(String reason, String detail) {
        TradeCancelReqDto dto = new TradeCancelReqDto();
        dto.setReason(reason);
        dto.setReasonDetail(detail);
        return dto;
    }

    private static ErrorCode errorOf(Runnable action) {
        return assertThrows(CustomException.class, action::run).getErrorCode();
    }

    private <T> List<T> published(Class<T> type) {
        ArgumentCaptor<Object> captor = ArgumentCaptor.forClass(Object.class);
        verify(eventPublisher, atLeast(0)).publishEvent(captor.capture());
        return captor.getAllValues().stream().filter(type::isInstance).map(type::cast).toList();
    }

    /** 알림 한 건과 거래 변경 이벤트 한 건이 나갔는지 확인하고 알림을 돌려준다. */
    private NotificationCreatedEvent assertPublished(User receiver, NotificationType notificationType, TradeChangedEvent.Type changedType) {
        List<NotificationCreatedEvent> notifications = published(NotificationCreatedEvent.class);
        assertEquals(1, notifications.size());
        assertEquals(receiver.getId(), notifications.get(0).receiverUserId());
        assertEquals(notificationType, notifications.get(0).type());
        assertEquals(List.of(changedType), published(TradeChangedEvent.class).stream().map(TradeChangedEvent::type).toList());
        return notifications.get(0);
    }

    // --- 수락·거절

    @Test
    void 수락하면_수락됨이고_공급글_물건은_그대로() {
        service.offerResponse(renterDetails, 100L, true);

        assertEquals(TradeStatus.ACCEPTED, trade.getTradeStatus());
        assertEquals(today, trade.getTradeResdate());
        assertEquals("학생회관", trade.getAppointmentPlace());
        assertEquals(ItemStatus.REGISTERED, item.getItemStatus());
        assertPublished(rentee, NotificationType.RENTAL_ACCEPT, TradeChangedEvent.Type.ACCEPTED);
        verify(tradeRepository).existsOverlappingTrade(item, TradeStatus.AGREED, today.plusDays(1), today.plusDays(3));
    }

    @Test
    void 요청글은_수락하면_매칭완료() {
        given(PostType.DEMAND, TradeStatus.REQUESTED);

        service.offerResponse(renteeDetails, 100L, true);

        assertEquals(TradeStatus.ACCEPTED, trade.getTradeStatus());
        assertEquals(ItemStatus.RENTING, item.getItemStatus());
        assertPublished(renter, NotificationType.RENTAL_ACCEPT, TradeChangedEvent.Type.ACCEPTED);
    }

    @Test
    void 시작일이_지난_신청은_수락할_수_없다() {
        trade = Trade.builder().id(100L).item(item).renter(renter).rentee(rentee).tradeStatus(TradeStatus.REQUESTED)
                .tradeStdate(today.minusDays(1)).tradeEndate(today.plusDays(1)).build();
        when(tradeRepository.findByIdForUpdate(100L)).thenReturn(Optional.of(trade));

        assertEquals(ErrorCode.TRADE_REQUEST_EXPIRED, errorOf(() -> service.offerResponse(renterDetails, 100L, true)));
        assertEquals(TradeStatus.REQUESTED, trade.getTradeStatus());
    }

    @Test
    void 거절() {
        service.offerResponse(renterDetails, 100L, false);

        assertEquals(TradeStatus.REJECTED, trade.getTradeStatus());
        assertPublished(rentee, NotificationType.RENTAL_REJECT, TradeChangedEvent.Type.REJECTED);
    }

    @Test
    void 당사자가_아니면_수락_거절_반납확인은_거래를_숨긴다() {
        for (Runnable action : List.<Runnable>of(
                () -> service.offerResponse(strangerDetails, 100L, true),
                () -> service.offerResponse(strangerDetails, 100L, false),
                () -> service.returnTradeCheck(strangerDetails, 100L))) {
            assertEquals(ErrorCode.TRADE_NOT_FOUND, errorOf(action));
        }
        // 당사자지만 역할이 반대면 기존 코드 그대로
        assertEquals(ErrorCode.RENTER_NOT_MATCHED, errorOf(() -> service.offerResponse(renteeDetails, 100L, true)));
        given(PostType.DEMAND, TradeStatus.REQUESTED);
        assertEquals(ErrorCode.REQUESTER_NOT_MATCHED, errorOf(() -> service.offerResponse(renterDetails, 100L, true)));

        // 권한이 없으면 아이템 행은 잠그지 않는다
        verify(itemRepository, never()).findByIdForUpdate(10L);
    }

    @Test
    void 이미_끝난_거래의_수락은_아이템을_잠그지_않는다() {
        given(PostType.SUPPLY, TradeStatus.REJECTED);

        assertEquals(ErrorCode.TRADE_STATUS_NOT_REQUESTED, errorOf(() -> service.offerResponse(renterDetails, 100L, true)));
        verify(itemRepository, never()).findByIdForUpdate(10L);
    }

    // --- 스케줄러용 메서드 경계

    @Test
    void 무응답_신청은_시작일_다음_날부터_닫는다() {
        LocalDate start = trade.getTradeStdate();

        assertTrue(service.closeUnansweredRequest(100L, start).isEmpty());
        assertEquals(TradeStatus.REQUESTED, trade.getTradeStatus());

        assertTrue(service.closeUnansweredRequest(100L, start.plusDays(1)).isPresent());
        assertEquals(TradeStatus.REJECTED, trade.getTradeStatus());
        assertTrue(service.closeUnansweredRequest(100L, start.plusDays(1)).isEmpty());
        assertEquals(1, published(TradeChangedEvent.class).size());
    }

    @Test
    void 전달_전_거래는_반납일_다음_날부터_미진행() {
        given(PostType.DEMAND, TradeStatus.SCHEDULED);
        LocalDate end = trade.getTradeEndate();

        assertTrue(service.closeNotProceeded(100L, end).isEmpty());
        assertEquals(TradeStatus.SCHEDULED, trade.getTradeStatus());

        assertTrue(service.closeNotProceeded(100L, end.plusDays(1)).isPresent());
        assertEquals(TradeStatus.NOT_PROCEEDED, trade.getTradeStatus());
        assertEquals(ItemStatus.REGISTERED, item.getItemStatus());
        assertTrue(service.closeNotProceeded(100L, end.plusDays(1)).isEmpty());
        assertEquals(1, published(TradeChangedEvent.class).size());
    }

    @Test
    void 반납_신고는_기준_시각까지_된_것만_자동_완료() {
        given(PostType.SUPPLY, TradeStatus.IN_PROGRESS);
        assertTrue(service.completeReportedReturn(100L, LocalDateTime.now()).isEmpty()); // 신고 없음

        trade.reportReturn();
        LocalDateTime reportedAt = trade.getReturnReportedAt();
        assertTrue(service.completeReportedReturn(100L, reportedAt.minusNanos(1)).isEmpty());
        assertEquals(TradeStatus.IN_PROGRESS, trade.getTradeStatus());

        assertTrue(service.completeReportedReturn(100L, reportedAt).isPresent());
        assertEquals(TradeStatus.RETURNED, trade.getTradeStatus());
        assertTrue(service.completeReportedReturn(100L, reportedAt).isEmpty());
        assertEquals(1, published(TradeChangedEvent.class).size());
    }

    // --- 철회

    @Test
    void 신청자가_철회하면_취소됨() {
        service.withdraw(renteeDetails, 100L);

        assertEquals(TradeStatus.CANCELED, trade.getTradeStatus());
        assertEquals(RENTEE_ID, trade.getCanceledByUserId());
        assertNull(trade.getCancelReason());
        assertPublished(renter, NotificationType.TRADE_CANCELED, TradeChangedEvent.Type.WITHDRAWN);
    }

    @Test
    void 철회는_신청자만_신청됨에서만() {
        assertEquals(ErrorCode.TRADE_ROLE_NOT_ALLOWED, errorOf(() -> service.withdraw(renterDetails, 100L)));
        assertEquals(ErrorCode.TRADE_NOT_FOUND, errorOf(() -> service.withdraw(strangerDetails, 100L)));

        given(PostType.SUPPLY, TradeStatus.ACCEPTED);
        assertEquals(ErrorCode.TRADE_STATUS_NOT_ALLOWED, errorOf(() -> service.withdraw(renteeDetails, 100L)));
        verifyNoInteractions(eventPublisher);
    }

    // --- 약속

    @Test
    void 글쓴이가_약속을_확정하면_약속_확정이고_UTC_로_저장() {
        given(PostType.SUPPLY, TradeStatus.ACCEPTED);
        OffsetDateTime at = today.plusDays(1).atTime(15, 0).atOffset(ZoneOffset.ofHours(9));

        service.setAppointment(renterDetails, 100L, appointment(at, "정문 앞"));

        assertEquals(TradeStatus.SCHEDULED, trade.getTradeStatus());
        assertEquals(LocalDateTime.of(today.plusDays(1), LocalTime.of(6, 0)), trade.getAppointmentAt());
        assertEquals("정문 앞", trade.getAppointmentPlace());
        NotificationCreatedEvent notification =
                assertPublished(rentee, NotificationType.TRADE_APPOINTMENT, TradeChangedEvent.Type.APPOINTMENT_SET);
        assertEquals("우산 약속이 " + at.format(java.time.format.DateTimeFormatter.ofPattern("M월 d일(E) a h:mm", java.util.Locale.KOREAN))
                + "로 정해졌어요.", notification.content());
    }

    @Test
    void 약속을_다시_정하면_변경_이벤트이고_빈_장소는_기존_값_유지() {
        given(PostType.SUPPLY, TradeStatus.SCHEDULED);
        trade.updateAppointmentPlace("학생회관");

        service.setAppointment(renterDetails, 100L, appointment(OffsetDateTime.now().plusHours(1), " "));

        assertEquals("학생회관", trade.getAppointmentPlace());
        assertPublished(rentee, NotificationType.TRADE_APPOINTMENT, TradeChangedEvent.Type.APPOINTMENT_CHANGED);
    }

    @Test
    void 약속_시각_장소가_잘못되면_거절() {
        given(PostType.SUPPLY, TradeStatus.ACCEPTED);
        OffsetDateTime afterEndDate = today.plusDays(4).atStartOfDay().atOffset(ZoneOffset.ofHours(9));
        OffsetDateTime ok = today.plusDays(1).atTime(12, 0).atOffset(ZoneOffset.ofHours(9));

        for (TradeAppointmentReqDto dto : List.of(
                appointment(null, null),
                appointment(OffsetDateTime.now().minusMinutes(1), null),
                appointment(afterEndDate, null),
                appointment(ok, "가".repeat(101)))) {
            assertEquals(ErrorCode.INVALID_APPOINTMENT, errorOf(() -> service.setAppointment(renterDetails, 100L, dto)));
        }
        assertEquals(TradeStatus.ACCEPTED, trade.getTradeStatus());
        assertEquals(ErrorCode.TRADE_ROLE_NOT_ALLOWED,
                errorOf(() -> service.setAppointment(renteeDetails, 100L, appointment(ok, null))));
        verifyNoInteractions(eventPublisher);
    }

    @Test
    void 시간대_표기가_없는_시각은_비워져_약속_오류가_된다() throws Exception {
        com.fasterxml.jackson.databind.ObjectMapper json = new com.fasterxml.jackson.databind.ObjectMapper();

        assertNull(json.readValue("{\"appointmentAt\":\"2026-03-10T15:00:00\"}", TradeAppointmentReqDto.class).getAppointmentAt());
        assertEquals(OffsetDateTime.of(2026, 3, 10, 15, 0, 0, 0, ZoneOffset.ofHours(9)),
                json.readValue("{\"appointmentAt\":\"2026-03-10T15:00:00+09:00\"}", TradeAppointmentReqDto.class).getAppointmentAt());
    }

    // --- 전달 완료

    @Test
    void 빌려주는_사람이_전달_완료하면_대여_중() {
        given(PostType.SUPPLY, TradeStatus.SCHEDULED);

        service.handOver(renterDetails, 100L);

        assertEquals(TradeStatus.IN_PROGRESS, trade.getTradeStatus());
        assertNotNull(trade.getHandedOverAt());
        assertEquals(ItemStatus.RENTING, item.getItemStatus());
        assertPublished(rentee, NotificationType.TRADE_HANDED_OVER, TradeChangedEvent.Type.HANDED_OVER);
    }

    @Test
    void 전달_완료는_빌려주는_사람만_수락_이후에만() {
        assertEquals(ErrorCode.TRADE_STATUS_NOT_ALLOWED, errorOf(() -> service.handOver(renterDetails, 100L)));

        given(PostType.SUPPLY, TradeStatus.ACCEPTED);
        assertEquals(ErrorCode.TRADE_ROLE_NOT_ALLOWED, errorOf(() -> service.handOver(renteeDetails, 100L)));
    }

    // --- 사유 취소

    @Test
    void 사유를_골라_취소하면_상대에게_알리고_요청글은_다시_모집() {
        given(PostType.DEMAND, TradeStatus.ACCEPTED);

        service.cancel(renteeDetails, 100L, cancelReason("SCHEDULE_CHANGED", "무시되는 값"));

        assertEquals(TradeStatus.CANCELED, trade.getTradeStatus());
        assertEquals("SCHEDULE_CHANGED", trade.getCancelReason());
        assertNull(trade.getCancelReasonDetail());
        assertEquals(ItemStatus.REGISTERED, item.getItemStatus());
        NotificationCreatedEvent notification =
                assertPublished(renter, NotificationType.TRADE_CANCELED, TradeChangedEvent.Type.CANCELED);
        assertEquals("빌리는이님이 우산 거래를 취소했어요. 사유: 일정이 바뀌었어요", notification.content());
    }

    @Test
    void 직접_입력_사유는_내용이_있어야_한다() {
        given(PostType.SUPPLY, TradeStatus.SCHEDULED);

        for (TradeCancelReqDto dto : List.of(
                cancelReason(null, null),
                cancelReason("UNKNOWN", null),
                cancelReason("OTHER", null),
                cancelReason("OTHER", "  "),
                cancelReason("OTHER", "가".repeat(101)))) {
            assertEquals(ErrorCode.INVALID_CANCEL_REASON, errorOf(() -> service.cancel(renterDetails, 100L, dto)));
        }
        assertEquals(TradeStatus.SCHEDULED, trade.getTradeStatus());

        service.cancel(renterDetails, 100L, cancelReason("OTHER", "사정이 생겼어요"));
        assertEquals("사정이 생겼어요", trade.getCancelReasonDetail());
    }

    @Test
    void 대여_중에는_취소할_수_없다() {
        given(PostType.SUPPLY, TradeStatus.IN_PROGRESS);

        assertEquals(ErrorCode.TRADE_STATUS_NOT_ALLOWED,
                errorOf(() -> service.cancel(renterDetails, 100L, cancelReason("NO_CONTACT", null))));
    }

    // --- 반납

    @Test
    void 반납했어요를_두_번_눌러도_알림은_한_번() {
        given(PostType.SUPPLY, TradeStatus.IN_PROGRESS);

        service.reportReturn(renteeDetails, 100L);
        LocalDateTime reportedAt = trade.getReturnReportedAt();
        service.reportReturn(renteeDetails, 100L);

        assertNotNull(reportedAt);
        assertEquals(reportedAt, trade.getReturnReportedAt());
        assertEquals(TradeStatus.IN_PROGRESS, trade.getTradeStatus());
        assertPublished(renter, NotificationType.RETURN_REQUEST, TradeChangedEvent.Type.RETURN_REPORTED);
    }

    @Test
    void 아직_못_받았어요는_신고를_지운다() {
        given(PostType.SUPPLY, TradeStatus.IN_PROGRESS);
        assertEquals(ErrorCode.TRADE_STATUS_NOT_ALLOWED, errorOf(() -> service.disputeReturn(renterDetails, 100L)));
        trade.reportReturn();
        assertEquals(ErrorCode.TRADE_ROLE_NOT_ALLOWED, errorOf(() -> service.disputeReturn(renteeDetails, 100L)));

        service.disputeReturn(renterDetails, 100L);

        assertNull(trade.getReturnReportedAt());
        assertEquals(TradeStatus.IN_PROGRESS, trade.getTradeStatus());
        assertPublished(rentee, NotificationType.RETURN_OVERDUE_RENTEE, TradeChangedEvent.Type.RETURN_DISPUTED);
    }

    @Test
    void 반납_확인하면_반납_완료() {
        given(PostType.SUPPLY, TradeStatus.IN_PROGRESS);
        item.updateItemStatus(ItemStatus.RENTING);

        service.returnTradeCheck(renterDetails, 100L);

        assertEquals(TradeStatus.RETURNED, trade.getTradeStatus());
        assertEquals(ItemStatus.REGISTERED, item.getItemStatus());
        assertPublished(rentee, NotificationType.RETURN_COMPLETE, TradeChangedEvent.Type.RETURNED);
        verify(tradeRepository, never()).findById(100L);
    }
}

package com.zigu.ziguwas.domains.trade.scheduler;

import com.zigu.ziguwas.domains.item.entity.Item;
import com.zigu.ziguwas.domains.item.entity.PostType;
import com.zigu.ziguwas.domains.notification.entity.NotificationType;
import com.zigu.ziguwas.domains.notification.event.NotificationCreatedEvent;
import com.zigu.ziguwas.domains.trade.entity.Trade;
import com.zigu.ziguwas.domains.trade.entity.TradeStatus;
import com.zigu.ziguwas.domains.trade.repository.TradeRepository;
import com.zigu.ziguwas.domains.user.entity.User;
import jakarta.persistence.EntityNotFoundException;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.scheduling.annotation.Scheduled;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 반납 알림: 반납일 당일부터 보내고, 당일과 기한 초과 문구를 나눈다. 시각을 기다리지 않도록 기준일을 직접 넘겨 시험한다. */
class TradeReturnReminderSchedulerTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 11, 24);

    private final TradeRepository tradeRepository = mock(TradeRepository.class);
    private final ApplicationEventPublisher publisher = mock(ApplicationEventPublisher.class);
    private final TradeReturnReminderScheduler scheduler = new TradeReturnReminderScheduler(tradeRepository, publisher);

    private Trade trade(long id, LocalDate endDate, long renterId, long renteeId) {
        User renter = mock(User.class);
        when(renter.getId()).thenReturn(renterId);
        User rentee = mock(User.class);
        when(rentee.getId()).thenReturn(renteeId);
        Item item = mock(Item.class);
        when(item.getId()).thenReturn(100L + id);
        when(item.getTitle()).thenReturn("카메라" + id);
        Trade trade = mock(Trade.class);
        when(trade.getId()).thenReturn(id);
        when(trade.getTradeEndate()).thenReturn(endDate);
        when(trade.getRenter()).thenReturn(renter);
        when(trade.getRentee()).thenReturn(rentee);
        when(trade.getItem()).thenReturn(item);
        return trade;
    }

    private List<NotificationCreatedEvent> run(Trade... trades) {
        when(tradeRepository.findAllByTradeStatusAndTradeEndateLessThanEqual(TradeStatus.IN_PROGRESS, TODAY))
                .thenReturn(List.of(trades));
        scheduler.remindReturns(TODAY);
        return published();
    }

    private List<NotificationCreatedEvent> published() {
        ArgumentCaptor<NotificationCreatedEvent> captor = ArgumentCaptor.forClass(NotificationCreatedEvent.class);
        verify(publisher, atLeast(0)).publishEvent(captor.capture());
        return captor.getAllValues();
    }

    @Test
    void 반납일이_오늘이면_임대인과_임차인에게_당일_알림() {
        List<NotificationCreatedEvent> events = run(trade(1, TODAY, 10, 20));

        assertEquals(2, events.size());
        NotificationCreatedEvent renter = events.get(0);
        assertEquals(10L, renter.receiverUserId());
        assertEquals(NotificationType.RETURN_OVERDUE_RENTER, renter.type());
        assertEquals("카메라1을(를) 받았나요? 반납을 확인해 주세요.", renter.content());

        NotificationCreatedEvent rentee = events.get(1);
        assertEquals(20L, rentee.receiverUserId());
        assertEquals(NotificationType.RETURN_OVERDUE_RENTEE, rentee.type());
        assertEquals("오늘이 반납일이에요", rentee.title());
        assertEquals("카메라1 반납하는 날이에요. 물건을 반납해 주세요.", rentee.content());
    }

    @Test
    void 반납일이_어제면_기한_초과_문구() {
        List<NotificationCreatedEvent> events = run(trade(2, TODAY.minusDays(1), 10, 20));

        assertEquals(2, events.size());
        NotificationCreatedEvent rentee = events.get(1);
        assertEquals(20L, rentee.receiverUserId());
        assertEquals("반납 기한 초과", rentee.title());
        assertEquals("카메라2 반납 기간이 지났어요. 반납해 주세요.", rentee.content());
    }

    @Test
    void 반납일이_내일이면_알림_없음() {
        List<NotificationCreatedEvent> events = run(trade(3, TODAY.plusDays(1), 10, 20));

        assertTrue(events.isEmpty());
        verify(publisher, never()).publishEvent(org.mockito.ArgumentMatchers.any(Object.class));
    }

    @Test
    void 어제_오늘_내일이_섞여_있으면_내일만_빠진다() {
        List<NotificationCreatedEvent> events = run(
                trade(1, TODAY.minusDays(1), 10, 20),
                trade(2, TODAY, 11, 21),
                trade(3, TODAY.plusDays(1), 12, 22));

        assertEquals(4, events.size());
        assertEquals(List.of(10L, 20L, 11L, 21L), events.stream().map(NotificationCreatedEvent::receiverUserId).toList());
        assertEquals(List.of("반납 확인 필요", "반납 기한 초과", "반납 확인 필요", "오늘이 반납일이에요"),
                events.stream().map(NotificationCreatedEvent::title).toList());
    }

    @Test
    void 반납했어요를_누른_거래에는_알림_없음() {
        Trade reported = trade(4, TODAY.minusDays(1), 10, 20);
        when(reported.getReturnReportedAt()).thenReturn(LocalDateTime.of(2026, 11, 23, 3, 0));
        supply(reported);

        assertTrue(run(reported).isEmpty());
    }

    @Test
    void 연체_첫날에만_다음_예약자에게_다음_거래_ID로_알린다() {
        Trade overdue = trade(5, TODAY.minusDays(1), 10, 20);
        supply(overdue);
        Trade reserved = trade(50, TODAY.plusDays(3), 10, 30);
        when(reserved.getTradeStatus()).thenReturn(TradeStatus.SCHEDULED);
        nextReservationOf(overdue, reserved);

        List<NotificationCreatedEvent> events = run(overdue);

        assertEquals(3, events.size());
        NotificationCreatedEvent next = events.get(2);
        assertEquals(30L, next.receiverUserId());
        assertEquals(NotificationType.TRADE_NEXT_RESERVATION, next.type());
        assertEquals("50", next.referenceId());
        assertEquals("앞서 빌린 분이 아직 카메라5을(를) 돌려주지 않았어요. 받기 어렵다면 '이전 대여 연체' 사유로 취소할 수 있어요.",
                next.content());
    }

    @Test
    void 다음_예약자가_아직_신청됨이면_철회할_수_있다고_안내() {
        Trade overdue = trade(5, TODAY.minusDays(1), 10, 20);
        supply(overdue);
        Trade requested = trade(50, TODAY.plusDays(3), 10, 30);
        when(requested.getTradeStatus()).thenReturn(TradeStatus.REQUESTED);
        nextReservationOf(overdue, requested);

        assertEquals("앞서 빌린 분이 아직 카메라5을(를) 돌려주지 않았어요. 받기 어렵다면 신청을 철회할 수 있어요.",
                run(overdue).get(2).content());
    }

    @Test
    void 다음_예약자가_수락됨이면_이전_대여_연체_사유로_취소_안내() {
        Trade overdue = trade(5, TODAY.minusDays(1), 10, 20);
        supply(overdue);
        Trade accepted = trade(50, TODAY.plusDays(3), 10, 30);
        when(accepted.getTradeStatus()).thenReturn(TradeStatus.ACCEPTED);
        nextReservationOf(overdue, accepted);

        assertEquals("앞서 빌린 분이 아직 카메라5을(를) 돌려주지 않았어요. 받기 어렵다면 '이전 대여 연체' 사유로 취소할 수 있어요.",
                run(overdue).get(2).content());
    }

    @Test
    void 저녁_알림은_한_거래가_실패해도_나머지를_보낸다() {
        Trade broken = trade(1, TODAY.plusDays(2), 10, 20);
        when(broken.getItem()).thenThrow(new EntityNotFoundException("지워진 물건"));
        Trade handover = trade(2, TODAY.plusDays(2), 11, 21);
        Trade brokenDue = trade(3, TODAY.plusDays(1), 12, 22);
        when(brokenDue.getItem()).thenThrow(new EntityNotFoundException("지워진 물건"));
        Trade due = trade(4, TODAY.plusDays(1), 13, 23);
        when(tradeRepository.findAllByTradeStatusInAndTradeStdate(TradeStatus.BEFORE_HANDOVER, TODAY))
                .thenReturn(List.of(broken, handover));
        when(tradeRepository.findAllByTradeStatusAndTradeEndate(TradeStatus.IN_PROGRESS, TODAY.plusDays(1)))
                .thenReturn(List.of(brokenDue, due));

        scheduler.remindEvening(TODAY);

        assertEquals(List.of(11L, 23L), published().stream().map(NotificationCreatedEvent::receiverUserId).toList());
    }

    @Test
    void 다음_예약자_알림이_실패해도_다음_거래의_반납_알림은_나간다() {
        Trade first = trade(1, TODAY.minusDays(1), 10, 20);
        supply(first);
        Trade next = trade(50, TODAY.plusDays(3), 10, 30);
        when(next.getItem()).thenThrow(new EntityNotFoundException("LAZY 로딩 실패"));
        nextReservationOf(first, next);

        assertEquals(4, run(first, trade(2, TODAY, 11, 21)).size());
    }

    @Test
    void 반납_알림은_한_거래가_실패해도_나머지를_보낸다() {
        Trade broken = trade(1, TODAY.minusDays(1), 10, 20);
        when(broken.getItem()).thenThrow(new EntityNotFoundException("지워진 물건"));

        List<NotificationCreatedEvent> events = run(broken, trade(2, TODAY, 11, 21));

        assertEquals(List.of(11L, 21L), events.stream().map(NotificationCreatedEvent::receiverUserId).toList());
    }

    @Test
    void 반납일_당일과_연체_이틀째에는_다음_예약자_알림_없음() {
        Trade dueToday = trade(6, TODAY, 10, 20);
        Trade secondDay = trade(7, TODAY.minusDays(2), 11, 21);
        supply(dueToday);
        supply(secondDay);
        nextReservationOf(dueToday, trade(60, TODAY.plusDays(3), 10, 30));
        nextReservationOf(secondDay, trade(70, TODAY.plusDays(3), 11, 31));

        assertEquals(4, run(dueToday, secondDay).size());
    }

    @Test
    void 다음_예약이_없거나_요청글이면_다음_예약자_알림_없음() {
        Trade noNext = trade(8, TODAY.minusDays(1), 10, 20);
        supply(noNext);
        Trade demand = trade(9, TODAY.minusDays(1), 11, 21);
        Item demandItem = demand.getItem();
        when(demandItem.getPostType()).thenReturn(PostType.DEMAND);
        nextReservationOf(demand, trade(90, TODAY.plusDays(3), 11, 31));

        assertEquals(4, run(noNext, demand).size());
    }

    @Test
    void 저녁에는_시작일_전달_확인과_반납_전날_안내를_보낸다() {
        Trade startsToday = trade(1, TODAY.plusDays(2), 10, 20);
        Trade dueTomorrow = trade(2, TODAY.plusDays(1), 11, 21);
        Trade reported = trade(3, TODAY.plusDays(1), 12, 22);
        when(reported.getReturnReportedAt()).thenReturn(LocalDateTime.of(2026, 11, 24, 3, 0));
        supply(dueTomorrow);
        supply(reported);
        nextReservationOf(dueTomorrow, trade(40, TODAY.plusDays(5), 11, 31));
        when(tradeRepository.findAllByTradeStatusInAndTradeStdate(TradeStatus.BEFORE_HANDOVER, TODAY))
                .thenReturn(List.of(startsToday));
        when(tradeRepository.findAllByTradeStatusAndTradeEndate(TradeStatus.IN_PROGRESS, TODAY.plusDays(1)))
                .thenReturn(List.of(dueTomorrow, reported));

        scheduler.remindEvening(TODAY);
        List<NotificationCreatedEvent> events = published();

        assertEquals(List.of(10L, 21L, 31L), events.stream().map(NotificationCreatedEvent::receiverUserId).toList());
        assertEquals(List.of(NotificationType.TRADE_HANDOVER_CHECK, NotificationType.RETURN_OVERDUE_RENTEE,
                NotificationType.TRADE_NEXT_RESERVATION), events.stream().map(NotificationCreatedEvent::type).toList());
        assertEquals("오늘 카메라1을(를) 전달하셨나요? 전달했다면 '물건 전달 완료'를 눌러 주세요.", events.get(0).content());
        assertEquals("내일이 카메라2 반납일이에요.", events.get(1).content());
        assertEquals("앞서 빌린 분의 반납일이 내일이에요. 늦어지면 바로 알려 드릴게요.", events.get(2).content());
        assertEquals("40", events.get(2).referenceId());
    }

    @Test
    void 실행_시각은_매일_오전_9시와_저녁_7시_KST() throws Exception {
        Scheduled morning = TradeReturnReminderScheduler.class.getMethod("remindOverdueReturns").getAnnotation(Scheduled.class);
        assertEquals("0 0 9 * * *", morning.cron());
        assertEquals("Asia/Seoul", morning.zone());

        Scheduled evening = TradeReturnReminderScheduler.class.getMethod("remindEveningNotices").getAnnotation(Scheduled.class);
        assertEquals("0 0 19 * * *", evening.cron());
        assertEquals("Asia/Seoul", evening.zone());
    }

    private void supply(Trade trade) {
        Item item = trade.getItem();
        when(item.getPostType()).thenReturn(PostType.SUPPLY);
    }

    private void nextReservationOf(Trade current, Trade next) {
        Item item = current.getItem();
        LocalDate endDate = current.getTradeEndate();
        when(tradeRepository.findFirstByItemAndTradeStatusInAndTradeStdateAfterOrderByTradeStdateAsc(
                item, List.of(TradeStatus.REQUESTED, TradeStatus.ACCEPTED, TradeStatus.SCHEDULED), endDate))
                .thenReturn(Optional.of(next));
    }
}

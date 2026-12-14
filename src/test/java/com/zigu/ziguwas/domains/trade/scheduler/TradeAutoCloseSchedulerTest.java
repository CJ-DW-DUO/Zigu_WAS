package com.zigu.ziguwas.domains.trade.scheduler;

import com.zigu.ziguwas.domains.block.repository.BlockRepository;
import com.zigu.ziguwas.domains.item.entity.Item;
import com.zigu.ziguwas.domains.item.entity.ItemStatus;
import com.zigu.ziguwas.domains.item.entity.PostType;
import com.zigu.ziguwas.domains.item.repository.ItemRepository;
import com.zigu.ziguwas.domains.notification.entity.NotificationType;
import com.zigu.ziguwas.domains.notification.event.NotificationCreatedEvent;
import com.zigu.ziguwas.domains.trade.entity.Trade;
import com.zigu.ziguwas.domains.trade.entity.TradeStatus;
import com.zigu.ziguwas.domains.trade.repository.TradeRepository;
import com.zigu.ziguwas.domains.trade.service.ItemBlockService;
import com.zigu.ziguwas.domains.trade.service.TradeService;
import com.zigu.ziguwas.domains.user.entity.User;
import com.zigu.ziguwas.domains.user.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 거래 자동 처리: 날짜·시각 경계, 두 번 실행해도 알림 1번, 한 건 실패 격리.
 * 상태 조건은 TradeService 에 있어 서비스는 진짜를 쓰고 저장소만 흉내 낸다. 후보 조회 조건은 TradeAutoClosePgTest 가 실DB 로 본다.
 */
class TradeAutoCloseSchedulerTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 12, 14);
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 14, 3, 10);

    private final TradeRepository tradeRepository = mock(TradeRepository.class);
    private final ItemRepository itemRepository = mock(ItemRepository.class);
    private final ApplicationEventPublisher publisher = mock(ApplicationEventPublisher.class);
    private final PlatformTransactionManager transactionManager = mock(PlatformTransactionManager.class);

    private final TradeService tradeService = new TradeService(tradeRepository, mock(UserRepository.class),
            itemRepository, mock(BlockRepository.class), mock(ItemBlockService.class), mock(ApplicationEventPublisher.class));
    private final TradeAutoCloseScheduler scheduler = new TradeAutoCloseScheduler(
            tradeRepository, tradeService, publisher, new TransactionTemplate(transactionManager));

    private final User renter = user(10L);
    private final User rentee = user(20L);

    private static User user(Long id) {
        User user = mock(User.class);
        when(user.getId()).thenReturn(id);
        return user;
    }

    private Item item(PostType postType) {
        Item item = mock(Item.class);
        when(item.getId()).thenReturn(100L);
        when(item.getTitle()).thenReturn("카메라");
        when(item.getPostType()).thenReturn(postType);
        return item;
    }

    private Trade.TradeBuilder trade(long id, TradeStatus status, LocalDate start, LocalDate end) {
        return Trade.builder().id(id).item(item(PostType.SUPPLY)).renter(renter).rentee(rentee)
                .tradeStdate(start).tradeEndate(end).tradeStatus(status);
    }

    private Trade stored(Trade trade) {
        when(tradeRepository.findByIdForUpdate(trade.getId())).thenReturn(Optional.of(trade));
        return trade;
    }

    private void unanswered(Long... ids) {
        when(tradeRepository.findIdsByStatusInAndStartDateBefore(List.of(TradeStatus.REQUESTED), TODAY))
                .thenReturn(List.of(ids));
    }

    private void notHandedOver(Long... ids) {
        when(tradeRepository.findIdsByStatusInAndEndDateBefore(TradeStatus.BEFORE_HANDOVER, TODAY))
                .thenReturn(List.of(ids));
    }

    private void reported(Long... ids) {
        when(tradeRepository.findIdsByStatusAndReturnReportedUntil(TradeStatus.IN_PROGRESS, NOW.minusHours(24)))
                .thenReturn(List.of(ids));
    }

    private List<NotificationCreatedEvent> published() {
        ArgumentCaptor<NotificationCreatedEvent> captor = ArgumentCaptor.forClass(NotificationCreatedEvent.class);
        verify(publisher, atLeast(0)).publishEvent(captor.capture());
        return captor.getAllValues();
    }

    @Test
    void 무응답_신청은_시작일_당일에는_두고_다음_날_닫는다() {
        Trade startsToday = stored(trade(1, TradeStatus.REQUESTED, TODAY, TODAY.plusDays(2)).build());
        Trade startedYesterday = stored(trade(2, TradeStatus.REQUESTED, TODAY.minusDays(1), TODAY.plusDays(2)).build());
        unanswered(1L, 2L);

        scheduler.closeExpiredTrades(TODAY);

        assertEquals(TradeStatus.REQUESTED, startsToday.getTradeStatus());
        assertEquals(TradeStatus.REJECTED, startedYesterday.getTradeStatus());
        List<NotificationCreatedEvent> events = published();
        assertEquals(1, events.size());
        assertEquals(20L, events.get(0).receiverUserId());
        assertEquals(NotificationType.RENTAL_REJECT, events.get(0).type());
        assertEquals("2", events.get(0).referenceId());
        assertEquals("응답이 없어 카메라 신청이 닫혔어요.", events.get(0).content());
    }

    @Test
    void 요청글_무응답_알림은_제안한_빌려주는_사람이_받는다() {
        stored(trade(3, TradeStatus.REQUESTED, TODAY.minusDays(1), TODAY).proposedByRenter(true).build());
        unanswered(3L);

        scheduler.closeExpiredTrades(TODAY);

        assertEquals(List.of(10L), published().stream().map(NotificationCreatedEvent::receiverUserId).toList());
    }

    @Test
    void 전달_없는_거래는_반납일_당일에는_두고_다음_날_미진행() {
        Trade endsToday = stored(trade(1, TradeStatus.SCHEDULED, TODAY.minusDays(2), TODAY).build());
        Item demandItem = item(PostType.DEMAND);
        Trade endedYesterday = stored(trade(2, TradeStatus.ACCEPTED, TODAY.minusDays(3), TODAY.minusDays(1))
                .item(demandItem).proposedByRenter(true).build());
        notHandedOver(1L, 2L);

        scheduler.closeExpiredTrades(TODAY);

        assertEquals(TradeStatus.SCHEDULED, endsToday.getTradeStatus());
        assertEquals(TradeStatus.NOT_PROCEEDED, endedYesterday.getTradeStatus());
        verify(demandItem).updateItemStatus(ItemStatus.REGISTERED);
        List<NotificationCreatedEvent> events = published();
        assertEquals(List.of(10L, 20L), events.stream().map(NotificationCreatedEvent::receiverUserId).toList());
        assertTrue(events.stream().allMatch(e -> e.type() == NotificationType.TRADE_CANCELED));
        assertEquals("물건 전달 기록이 없어 카메라 거래가 '거래 미진행'으로 끝났어요.", events.get(0).content());
    }

    @Test
    void 반납_신고_23시간_59분은_두고_24시간이면_완료() {
        Trade early = stored(trade(1, TradeStatus.IN_PROGRESS, TODAY.minusDays(2), TODAY)
                .returnReportedAt(NOW.minusHours(24).plusMinutes(1)).build());
        Trade due = stored(trade(2, TradeStatus.IN_PROGRESS, TODAY.minusDays(2), TODAY)
                .returnReportedAt(NOW.minusHours(24)).build());
        reported(1L, 2L);

        scheduler.completeReportedReturns(NOW);

        assertEquals(TradeStatus.IN_PROGRESS, early.getTradeStatus());
        assertEquals(TradeStatus.RETURNED, due.getTradeStatus());
        List<NotificationCreatedEvent> events = published();
        assertEquals(List.of(10L, 20L), events.stream().map(NotificationCreatedEvent::receiverUserId).toList());
        assertTrue(events.stream().allMatch(e -> e.type() == NotificationType.RETURN_COMPLETE));
        assertEquals("반납 신고 후 24시간이 지나 카메라 반납이 완료됐어요.", events.get(0).content());
    }

    @Test
    void 두_번_실행해도_알림은_한_번() {
        stored(trade(1, TradeStatus.REQUESTED, TODAY.minusDays(1), TODAY).build());
        stored(trade(2, TradeStatus.IN_PROGRESS, TODAY.minusDays(2), TODAY).returnReportedAt(NOW.minusDays(2)).build());
        unanswered(1L);
        reported(2L);

        scheduler.closeExpiredTrades(TODAY);
        scheduler.closeExpiredTrades(TODAY);
        scheduler.completeReportedReturns(NOW);
        scheduler.completeReportedReturns(NOW);

        assertEquals(3, published().size()); // 무응답 1 + 반납 완료 2
    }

    @Test
    void 한_거래가_실패해도_나머지는_처리한다() {
        when(tradeRepository.findByIdForUpdate(1L)).thenThrow(new IllegalStateException("boom"));
        Trade next = stored(trade(2, TradeStatus.REQUESTED, TODAY.minusDays(1), TODAY).build());
        unanswered(1L, 2L);

        scheduler.closeExpiredTrades(TODAY);

        assertEquals(TradeStatus.REJECTED, next.getTradeStatus());
        assertEquals(1, published().size());
        verify(transactionManager, times(1)).rollback(any());
        verify(transactionManager, times(1)).commit(any());
    }

    @Test
    void 실행_시각은_매일_9시와_매시_10분_KST() throws Exception {
        Scheduled daily = TradeAutoCloseScheduler.class.getMethod("closeExpiredTrades").getAnnotation(Scheduled.class);
        assertEquals("0 0 9 * * *", daily.cron());
        assertEquals("Asia/Seoul", daily.zone());

        Scheduled hourly = TradeAutoCloseScheduler.class.getMethod("completeReportedReturns").getAnnotation(Scheduled.class);
        assertEquals("0 10 * * * *", hourly.cron());
        assertEquals("Asia/Seoul", hourly.zone());
    }
}

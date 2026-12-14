package com.zigu.ziguwas.domains.trade.scheduler;

import com.zigu.ziguwas.domains.item.entity.Item;
import com.zigu.ziguwas.domains.item.entity.ItemCategory;
import com.zigu.ziguwas.domains.notification.entity.NotificationType;
import com.zigu.ziguwas.domains.notification.event.NotificationCreatedEvent;
import com.zigu.ziguwas.domains.trade.entity.Trade;
import com.zigu.ziguwas.domains.trade.entity.TradeStatus;
import com.zigu.ziguwas.domains.trade.repository.TradeRepository;
import com.zigu.ziguwas.domains.trade.service.ItemBlockService;
import com.zigu.ziguwas.domains.trade.service.TradeService;
import com.zigu.ziguwas.domains.university.entity.University;
import com.zigu.ziguwas.domains.user.entity.NotificationSetting;
import com.zigu.ziguwas.domains.user.entity.User;
import com.zigu.ziguwas.exception.CustomException;
import com.zigu.ziguwas.exception.ErrorCode;
import com.zigu.ziguwas.security.CustomUserDetails;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 스케줄러 검증 — 실제 PostgreSQL 에 붙어(env 가드) 후보 조회 경계와 거래 행 잠금을 확인한다.
 * 동시 처리를 보려면 커밋이 필요해 테스트 트랜잭션을 끄고, 만든 행은 끝나고 지운다.
 * 날짜를 2000년으로 둬 같은 DB 의 다른 거래는 후보에 들지 않는다.
 * 실행: ZIGU_VERIFY_STEP=tradeflow ./gradlew test --tests '*TradeAutoClosePgTest'
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@EnabledIfEnvironmentVariable(named = "ZIGU_VERIFY_STEP", matches = "tradeflow")
@Import({TradeAutoCloseScheduler.class, TradeReturnReminderScheduler.class, TradeService.class, ItemBlockService.class})
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@RecordApplicationEvents
class TradeAutoClosePgTest {

    private static final LocalDate DAY = LocalDate.of(2000, 1, 10);
    private static final LocalDateTime REPORTED = DAY.atTime(3, 0);
    private static final LocalDateTime NOW = REPORTED.plusHours(25);

    @Autowired TradeRepository trades;
    @Autowired TradeService tradeService;
    @Autowired TradeAutoCloseScheduler scheduler;
    @Autowired TradeReturnReminderScheduler reminder;
    @Autowired TransactionTemplate tx;
    @Autowired EntityManager em;
    @Autowired ApplicationEvents events;

    private University univ;
    private User renter;
    private User rentee;
    private Item item;

    @BeforeEach
    void setUp() {
        String unique = "tf" + System.nanoTime();
        tx.executeWithoutResult(status -> {
            univ = new University(null, unique, unique + ".ac.kr");
            em.persist(univ);
            renter = user("renter@" + unique);
            rentee = user("rentee@" + unique);
            item = Item.builder().user(renter).title("카메라").category(ItemCategory.ETC)
                    .description("설명").dayPerPrice(1000L).build();
            em.persist(item);
        });
    }

    @AfterEach
    void tearDown() {
        tx.executeWithoutResult(status -> {
            delete("delete from trade where renter_id in (select id from users where univ_id = ?1)", univ.getUnivId());
            delete("delete from item where user_id in (select id from users where univ_id = ?1)", univ.getUnivId());
            delete("delete from users where univ_id = ?1", univ.getUnivId());
            delete("delete from university where univ_id = ?1", univ.getUnivId());
        });
    }

    private void delete(String sql, Long id) {
        em.createNativeQuery(sql).setParameter(1, id).executeUpdate();
    }

    private User user(String email) {
        User user = User.builder().univ(univ).email(email).nickname("이름").password("x")
                .notificationSetting(NotificationSetting.builder().build()).build();
        em.persist(user);
        return user;
    }

    private Long save(TradeStatus status, LocalDate start, LocalDate end, LocalDateTime reportedAt) {
        return trades.save(Trade.builder().item(item).renter(renter).rentee(rentee).dayPerPrice(1000L)
                .period(1L).tradeStatus(status).tradeStdate(start).tradeEndate(end).tradeReqdate(start)
                .returnReportedAt(reportedAt).build()).getId();
    }

    private Trade load(Long id) {
        return trades.findById(id).orElseThrow();
    }

    @Test
    void 후보_조회는_날짜와_시각_경계를_지킨다() {
        Long requested = save(TradeStatus.REQUESTED, DAY, DAY.plusDays(1), null);
        Long scheduled = save(TradeStatus.SCHEDULED, DAY, DAY.plusDays(1), null);
        Long reported = save(TradeStatus.IN_PROGRESS, DAY, DAY.plusDays(1), REPORTED);

        assertTrue(!trades.findIdsByStatusInAndStartDateBefore(List.of(TradeStatus.REQUESTED), DAY).contains(requested));
        assertTrue(trades.findIdsByStatusInAndStartDateBefore(List.of(TradeStatus.REQUESTED), DAY.plusDays(1)).contains(requested));
        assertTrue(!trades.findIdsByStatusInAndEndDateBefore(TradeStatus.BEFORE_HANDOVER, DAY.plusDays(1)).contains(scheduled));
        assertTrue(trades.findIdsByStatusInAndEndDateBefore(TradeStatus.BEFORE_HANDOVER, DAY.plusDays(2)).contains(scheduled));
        assertTrue(!trades.findIdsByStatusAndReturnReportedUntil(TradeStatus.IN_PROGRESS, REPORTED.minusMinutes(1)).contains(reported));
        assertTrue(trades.findIdsByStatusAndReturnReportedUntil(TradeStatus.IN_PROGRESS, REPORTED).contains(reported));
    }

    @Test
    void 다음_예약자는_반납일_뒤에_시작하는_가장_이른_대기_거래() {
        save(TradeStatus.REQUESTED, DAY, DAY, null);                                     // 반납일에 시작 — 제외
        save(TradeStatus.CANCELED, DAY.plusDays(1), DAY.plusDays(1), null);              // 끝난 거래 — 제외
        save(TradeStatus.SCHEDULED, DAY.plusDays(5), DAY.plusDays(6), null);
        Long nearest = save(TradeStatus.REQUESTED, DAY.plusDays(2), DAY.plusDays(3), null);

        Long found = trades.findFirstByItemAndTradeStatusInAndTradeStdateAfterOrderByTradeStdateAsc(
                        item, List.of(TradeStatus.REQUESTED, TradeStatus.ACCEPTED, TradeStatus.SCHEDULED), DAY)
                .orElseThrow().getId();

        assertEquals(nearest, found);
    }

    // 빌려주는 사람의 '아직 못 받았어요' 버튼
    private void dispute(Long tradeId) {
        tradeService.disputeReturn(new CustomUserDetails(renter), tradeId);
    }

    // 버튼도 알림을 보내므로 자동 완료 알림만 센다
    private long returnCompleteCount() {
        return events.stream(NotificationCreatedEvent.class)
                .filter(e -> e.type() == NotificationType.RETURN_COMPLETE).count();
    }

    @Test
    void 못_받았어요가_먼저_잠그면_자동_완료는_기다렸다가_아무것도_안_한다() throws Exception {
        Long id = save(TradeStatus.IN_PROGRESS, DAY, DAY.plusDays(1), REPORTED);
        CountDownLatch locked = new CountDownLatch(1);
        AtomicBoolean disputeDone = new AtomicBoolean();

        CompletableFuture<Void> button = CompletableFuture.runAsync(() -> tx.executeWithoutResult(status -> {
            dispute(id);
            locked.countDown();
            sleep();
            disputeDone.set(true);
        }));
        assertTrue(locked.await(5, TimeUnit.SECONDS));
        scheduler.completeReportedReturns(NOW); // 커밋 전이라 후보에는 들고, 잠금에서 기다린다

        assertTrue(disputeDone.get(), "잠금을 기다리지 않고 지나감");
        button.get(5, TimeUnit.SECONDS);
        assertEquals(TradeStatus.IN_PROGRESS, load(id).getTradeStatus());
        assertNull(load(id).getReturnReportedAt());
        assertEquals(0, returnCompleteCount());
    }

    @Test
    void 자동_완료가_먼저_잠그면_못_받았어요는_반영되지_않는다() throws Exception {
        Long id = save(TradeStatus.IN_PROGRESS, DAY, DAY.plusDays(1), REPORTED);
        CountDownLatch locked = new CountDownLatch(1);

        CompletableFuture<Void> auto = CompletableFuture.runAsync(() -> tx.executeWithoutResult(status -> {
            assertTrue(tradeService.completeReportedReturn(id, NOW.minusHours(24)).isPresent());
            locked.countDown();
            sleep();
        }));
        assertTrue(locked.await(5, TimeUnit.SECONDS));
        CustomException rejected = assertThrows(CustomException.class, () -> dispute(id));

        auto.get(5, TimeUnit.SECONDS);
        assertEquals(ErrorCode.TRADE_STATUS_NOT_ALLOWED, rejected.getErrorCode());
        assertEquals(TradeStatus.RETURNED, load(id).getTradeStatus());
        assertNotNull(load(id).getReturnReportedAt());
    }

    @Test
    void 스케줄러를_두_번_돌려도_완료와_알림은_한_번() {
        Long id = save(TradeStatus.IN_PROGRESS, DAY, DAY.plusDays(1), REPORTED);

        scheduler.completeReportedReturns(NOW);
        scheduler.completeReportedReturns(NOW);

        assertEquals(TradeStatus.RETURNED, load(id).getTradeStatus());
        assertEquals(2, returnCompleteCount()); // 양쪽 1건씩
    }

    @Test
    void 지워진_물건의_거래가_있어도_나머지_알림은_나가고_커밋된다() {
        save(TradeStatus.SCHEDULED, DAY, DAY.plusDays(1), null);
        tx.executeWithoutResult(status -> delete("update item set is_deleted = true where item_id = ?1", item.getId()));
        item = tx.execute(status -> {
            Item other = Item.builder().user(renter).title("삼각대").category(ItemCategory.ETC)
                    .description("설명").dayPerPrice(1000L).build();
            em.persist(other);
            return other;
        });
        save(TradeStatus.SCHEDULED, DAY, DAY.plusDays(1), null);

        // 운영 메서드처럼 읽기 전용으로. 롤백 전용이 됐다면 커밋에서 예외가 난다 (알림은 커밋 뒤에 저장된다)
        TransactionTemplate readOnly = new TransactionTemplate(tx.getTransactionManager());
        readOnly.setReadOnly(true);
        readOnly.executeWithoutResult(status -> reminder.remindEvening(DAY));

        assertEquals(List.of("삼각대"), events.stream(NotificationCreatedEvent.class)
                .map(NotificationCreatedEvent::itemTitle).toList());
    }

    private static void sleep() {
        try {
            Thread.sleep(700);
        } catch (InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }
}

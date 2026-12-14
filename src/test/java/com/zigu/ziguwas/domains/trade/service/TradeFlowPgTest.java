package com.zigu.ziguwas.domains.trade.service;

import com.zigu.ziguwas.config.Kst;
import com.zigu.ziguwas.domains.item.entity.Item;
import com.zigu.ziguwas.domains.item.entity.ItemCategory;
import com.zigu.ziguwas.domains.item.entity.PostType;
import com.zigu.ziguwas.domains.item.repository.ItemRepository;
import com.zigu.ziguwas.domains.notification.entity.Notification;
import com.zigu.ziguwas.domains.notification.entity.NotificationType;
import com.zigu.ziguwas.domains.trade.dto.request.TradeOfferReqDto;
import com.zigu.ziguwas.domains.trade.entity.Trade;
import com.zigu.ziguwas.domains.trade.entity.TradeStatus;
import com.zigu.ziguwas.domains.trade.repository.TradeRepository;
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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 거래 흐름 검증 — 실제 PostgreSQL 에 붙어(env 가드) 행 잠금과 DB 제약을 확인한다.
 * 만든 행만 지운다. 새 상태·알림 종류 저장 확인은 CHECK 제약이 옛 목록이 아닌 새 DB 에서 해야 한다.
 * 실행: ZIGU_VERIFY_STEP=tradeflow ./gradlew test --tests '*TradeFlowPgTest'
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@EnabledIfEnvironmentVariable(named = "ZIGU_VERIFY_STEP", matches = "tradeflow")
@Import({TradeService.class, ItemBlockService.class})
@Transactional(propagation = Propagation.NOT_SUPPORTED) // 스레드마다 실제 트랜잭션을 커밋해야 잠금이 보인다
class TradeFlowPgTest {

    @Autowired TradeService tradeService;
    @Autowired TradeRepository tradeRepository;
    @Autowired ItemRepository itemRepository;
    @Autowired EntityManager em;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager transactionManager;

    TransactionTemplate tx;
    University univ;
    User owner;
    User borrower;
    User otherBorrower;
    Item item;
    final LocalDate start = Kst.today().plusDays(1);
    final LocalDate end = start.plusDays(2);

    @BeforeEach
    void setUp() {
        tx = new TransactionTemplate(transactionManager);
        String run = String.valueOf(System.nanoTime());
        tx.executeWithoutResult(status -> {
            univ = new University(null, "테스트대", run + ".ac.kr");
            em.persist(univ);
            owner = user("owner-" + run);
            borrower = user("borrower-" + run);
            otherBorrower = user("other-" + run);
            item = Item.builder().user(owner).title("우산").description("설명").category(ItemCategory.ELECTRONICS)
                    .dayPerPrice(1000L).postType(PostType.SUPPLY).tradeLocation("학생회관").build();
            em.persist(item);
        });
    }

    private User user(String name) {
        User user = User.builder().univ(univ).email(name + "@x.ac.kr").nickname(name).password("x")
                .notificationSetting(NotificationSetting.builder().build()).build();
        em.persist(user);
        return user;
    }

    @AfterEach
    void cleanUp() {
        jdbc.update("DELETE FROM trade WHERE item_id = ?", item.getId());
        jdbc.update("DELETE FROM item WHERE item_id = ?", item.getId());
        jdbc.update("DELETE FROM notification WHERE user_id = ?", owner.getId());
        jdbc.update("DELETE FROM users WHERE id IN (?, ?, ?)", owner.getId(), borrower.getId(), otherBorrower.getId());
        jdbc.update("DELETE FROM university WHERE univ_id = ?", univ.getUnivId());
    }

    private Trade saveTrade(TradeStatus status) {
        return tradeRepository.save(Trade.builder().item(item).renter(owner).rentee(borrower)
                .dayPerPrice(1000L).period(3L).tradeStatus(status)
                .tradeStdate(start).tradeEndate(end).tradeReqdate(Kst.today()).build());
    }

    private void offer(User rentee) {
        TradeOfferReqDto dto = new TradeOfferReqDto();
        dto.setItemId(item.getId());
        dto.setStartDate(start);
        dto.setEndDate(end);
        tradeService.tradeOffer(new CustomUserDetails(rentee), dto);
    }

    /** 잠금을 쥔 채로 두 요청을 동시에 보내 둘 다 기다리게 한 뒤 풀고, 각 요청의 실패 코드(성공은 null)를 돌려준다. */
    private List<ErrorCode> race(Runnable lock, Runnable first, Runnable second) {
        List<CompletableFuture<ErrorCode>> results = new ArrayList<>();
        tx.executeWithoutResult(status -> {
            lock.run();
            results.add(CompletableFuture.supplyAsync(() -> errorOf(first)));
            results.add(CompletableFuture.supplyAsync(() -> errorOf(second)));
            sleep(1000);
            assertFalse(results.get(0).isDone(), "첫 번째 요청이 잠금을 기다려야 한다");
            assertFalse(results.get(1).isDone(), "두 번째 요청이 잠금을 기다려야 한다");
        });
        return results.stream().map(result -> result.orTimeout(10, TimeUnit.SECONDS).join()).toList();
    }

    private static ErrorCode errorOf(Runnable action) {
        try {
            action.run();
            return null;
        } catch (CustomException e) {
            return e.getErrorCode();
        }
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void 같은_기간을_동시에_신청하면_하나만_저장된다() {
        List<ErrorCode> errors = race(() -> itemRepository.findByIdForUpdate(item.getId()),
                () -> offer(borrower),
                () -> offer(otherBorrower));

        assertEquals(1, errors.stream().filter(e -> e == null).count(), errors.toString());
        assertTrue(errors.contains(ErrorCode.TRADE_PERIOD_CONFLICT), errors.toString());
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM trade WHERE item_id = ?", Integer.class, item.getId()));
    }

    @Test
    void 수락과_철회를_동시에_눌러도_하나만_반영된다() {
        Long tradeId = saveTrade(TradeStatus.REQUESTED).getId();

        List<ErrorCode> errors = race(() -> tradeRepository.findByIdForUpdate(tradeId),
                () -> tradeService.offerResponse(new CustomUserDetails(owner), tradeId, true),
                () -> tradeService.withdraw(new CustomUserDetails(borrower), tradeId));

        assertEquals(1, errors.stream().filter(e -> e == null).count(), errors.toString());
        String expected = errors.get(0) == null ? "ACCEPTED" : "CANCELED";
        assertEquals(expected, jdbc.queryForObject("SELECT trade_status FROM trade WHERE trade_id = ?", String.class, tradeId));
    }

    @Test
    void 요청글_제안_2건을_동시에_수락하면_하나만_성공한다() {
        // 글을 borrower 의 요청글로 바꾼다. 두 제안은 기간이 안 겹쳐서 '이미 매칭된 요청글' 확인만이 두 번째를 막는다.
        jdbc.update("UPDATE item SET post_type = 'DEMAND', user_id = ? WHERE item_id = ?", borrower.getId(), item.getId());
        Long first = saveProposal(owner, start);
        Long second = saveProposal(otherBorrower, start.plusDays(10));

        List<ErrorCode> errors = race(() -> itemRepository.findByIdForUpdate(item.getId()),
                () -> tradeService.offerResponse(new CustomUserDetails(borrower), first, true),
                () -> tradeService.offerResponse(new CustomUserDetails(borrower), second, true));

        assertEquals(1, errors.stream().filter(e -> e == null).count(), errors.toString());
        assertTrue(errors.contains(ErrorCode.ITEM_ALREADY_RENTING), errors.toString());
        assertEquals(1, jdbc.queryForObject(
                "SELECT count(*) FROM trade WHERE item_id = ? AND trade_status = 'ACCEPTED'", Integer.class, item.getId()));
    }

    @Test
    void 기간이_겹치는_신청_2건을_동시에_수락하면_하나만_성공한다() {
        // 신청 잠금이 생기기 전에 쌓인 겹치는 신청을 흉내낸다
        Long first = saveTrade(TradeStatus.REQUESTED).getId();
        Long second = tradeRepository.save(Trade.builder().item(item).renter(owner).rentee(otherBorrower)
                .dayPerPrice(1000L).period(3L).tradeStatus(TradeStatus.REQUESTED)
                .tradeStdate(start).tradeEndate(end).tradeReqdate(Kst.today()).build()).getId();

        List<ErrorCode> errors = race(() -> itemRepository.findByIdForUpdate(item.getId()),
                () -> tradeService.offerResponse(new CustomUserDetails(owner), first, true),
                () -> tradeService.offerResponse(new CustomUserDetails(owner), second, true));

        assertEquals(1, errors.stream().filter(e -> e == null).count(), errors.toString());
        assertTrue(errors.contains(ErrorCode.TRADE_PERIOD_CONFLICT), errors.toString());
    }

    @Test
    void 지워진_물건의_거래_버튼은_DELETED_ITEM() {
        Long tradeId = saveTrade(TradeStatus.REQUESTED).getId();
        jdbc.update("UPDATE item SET is_deleted = true WHERE item_id = ?", item.getId());

        assertEquals(ErrorCode.DELETED_ITEM,
                errorOf(() -> tradeService.withdraw(new CustomUserDetails(borrower), tradeId)));
        assertEquals(ErrorCode.DELETED_ITEM,
                errorOf(() -> tradeService.offerResponse(new CustomUserDetails(owner), tradeId, false)));
        assertEquals(ErrorCode.DELETED_ITEM,
                errorOf(() -> tradeService.offerResponse(new CustomUserDetails(owner), tradeId, true)));
    }

    private Long saveProposal(User renter, LocalDate from) {
        return tradeRepository.save(Trade.builder().item(item).renter(renter).rentee(borrower).proposedByRenter(true)
                .dayPerPrice(1000L).period(3L).tradeStatus(TradeStatus.REQUESTED)
                .tradeStdate(from).tradeEndate(from.plusDays(2)).tradeReqdate(Kst.today()).build()).getId();
    }

    @Test
    void 새_문자열_칸에는_CHECK_제약이_없다() {
        List<String> checks = jdbc.queryForList(
                "SELECT pg_get_constraintdef(oid) FROM pg_constraint WHERE conrelid = 'trade'::regclass AND contype = 'c'",
                String.class);

        assertTrue(checks.stream().noneMatch(c -> c.contains("cancel_reason") || c.contains("appointment_place")), checks.toString());
    }

    @Test
    void 새_상태와_새_알림_종류가_저장된다() {
        for (TradeStatus status : TradeStatus.values()) {
            saveTrade(status);
        }
        tx.executeWithoutResult(s -> {
            for (NotificationType type : NotificationType.values()) {
                em.persist(Notification.builder().userId(owner.getId()).notificationType(type)
                        .recTime(LocalDateTime.now()).isRead(false).build());
            }
        });

        assertEquals(TradeStatus.values().length,
                jdbc.queryForObject("SELECT count(*) FROM trade WHERE item_id = ?", Integer.class, item.getId()));
        assertEquals(NotificationType.values().length,
                jdbc.queryForObject("SELECT count(*) FROM notification WHERE user_id = ?", Integer.class, owner.getId()));
    }
}

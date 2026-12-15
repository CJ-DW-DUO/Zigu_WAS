package com.zigu.ziguwas.domains.notification;

import com.zigu.ziguwas.domains.notification.entity.Notification;
import com.zigu.ziguwas.domains.notification.entity.NotificationType;
import com.zigu.ziguwas.domains.notification.event.NotificationCreatedEvent;
import com.zigu.ziguwas.domains.notification.repository.NotificationRepository;
import com.zigu.ziguwas.domains.notification.service.NotificationService;
import com.zigu.ziguwas.domains.notification.service.PushNotificationService;
import com.zigu.ziguwas.domains.university.entity.University;
import com.zigu.ziguwas.domains.user.entity.NotificationSetting;
import com.zigu.ziguwas.domains.user.entity.User;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.verify;

/**
 * C-04 — 알림을 저장한 뒤 Expo 푸시를 보낼 때는 알림이 이미 커밋돼 있고, 푸시를 보내는 동안 DB 트랜잭션(=연결)을 쥐고 있지 않아야 한다.
 * 실DB 에 붙어(env 가드) 확인한다. 실행: ZIGU_VERIFY_STEP=tradeflow ./gradlew test --tests '*NotificationPushAfterCommitPgTest'
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@EnabledIfEnvironmentVariable(named = "ZIGU_VERIFY_STEP", matches = "tradeflow")
@Import(NotificationService.class)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class NotificationPushAfterCommitPgTest {

    @Autowired PlatformTransactionManager transactionManager;
    @Autowired EntityManager em;
    @Autowired NotificationRepository notifications;
    @Autowired NotificationService notificationService;
    @MockitoBean PushNotificationService pushNotificationService;

    private Long userId;
    private Long univId;

    @AfterEach
    void tearDown() {
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        tx.executeWithoutResult(status -> {
            for (String sql : new String[]{
                    "delete from notification where user_id = :id",
                    "delete from users where id = :id"}) {
                em.createNativeQuery(sql).setParameter("id", userId).executeUpdate();
            }
            em.createNativeQuery("delete from university where univ_id = :id").setParameter("id", univId).executeUpdate();
        });
    }

    @Test
    void 푸시는_알림이_커밋된_뒤_트랜잭션_밖에서_호출된다() {
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            University univ = new University(null, "시험대", System.nanoTime() + ".ac.kr");
            em.persist(univ);
            univId = univ.getUnivId();
            User user = User.builder().univ(univ).email("push" + System.nanoTime() + "@t.ac.kr").nickname("p" + System.nanoTime())
                    .password("x").notificationSetting(NotificationSetting.builder().build()).build();
            em.persist(user);
            userId = user.getId();
        });

        AtomicBoolean transactionActive = new AtomicBoolean(true);
        AtomicReference<Boolean> visibleFromOtherConnection = new AtomicReference<>();
        doAnswer(invocation -> {
            Notification saved = invocation.getArgument(0);
            transactionActive.set(TransactionSynchronizationManager.isActualTransactionActive());
            // 다른 스레드(=다른 DB 연결)에서 보이면 커밋된 것이다
            visibleFromOtherConnection.set(CompletableFuture
                    .supplyAsync(() -> notifications.findById(saved.getId()).isPresent()).join());
            return null;
        }).when(pushNotificationService).send(any(Notification.class));

        notificationService.createNotification(
                new NotificationCreatedEvent(userId, NotificationType.CHAT, "t", "c", "room1", 1L, "i"));

        verify(pushNotificationService).send(any(Notification.class));
        assertFalse(transactionActive.get(), "푸시를 보내는 동안 DB 트랜잭션(연결)을 쥐고 있으면 안 된다");
        assertNotNull(visibleFromOtherConnection.get());
        assertTrue(visibleFromOtherConnection.get(), "푸시 전에 알림이 커밋돼 있어야 한다");
    }
}

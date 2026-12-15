package com.zigu.ziguwas.domains.user;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zigu.ziguwas.domains.notification.dto.request.PushTokenRegisterReqDto;
import com.zigu.ziguwas.domains.notification.repository.PushTokenRepository;
import com.zigu.ziguwas.domains.notification.service.PushTokenService;
import com.zigu.ziguwas.domains.university.entity.University;
import com.zigu.ziguwas.domains.user.dto.auth.request.LoginReqDto;
import com.zigu.ziguwas.domains.user.entity.NotificationSetting;
import com.zigu.ziguwas.domains.user.entity.User;
import com.zigu.ziguwas.domains.user.service.AuthService;
import com.zigu.ziguwas.exception.CustomException;
import com.zigu.ziguwas.exception.ErrorCode;
import com.zigu.ziguwas.kv.KeyValueService;
import com.zigu.ziguwas.kv.RateLimiter;
import com.zigu.ziguwas.security.JwtUtil;
import com.zigu.ziguwas.security.TokenService;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

/**
 * 횟수 제한이 실제 PostgreSQL 에서도 정확한지 — 동시에 로그인해도 정확히 5건만 비밀번호 검사에 들어가고,
 * 푸시 토큰 등록은 예외로 끝나도 횟수가 남으며 6번째 등록 때 가장 오래된 토큰이 지워진다.
 * 운영 DB 연결 풀(5개)과 같은 크기로 돌려, 연결을 쥔 채 기다리는 구조가 있으면 여기서 멈추거나 실패한다.
 * 실행: ZIGU_VERIFY_STEP=tradeflow ./gradlew test --tests '*RateLimitPgTest'
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@EnabledIfEnvironmentVariable(named = "ZIGU_VERIFY_STEP", matches = "tradeflow")
@TestPropertySource(properties = "spring.datasource.hikari.maximum-pool-size=5")
@Import({AuthService.class, RateLimiter.class, KeyValueService.class, PushTokenService.class})
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class RateLimitPgTest {

    @Autowired PlatformTransactionManager transactionManager;
    @Autowired EntityManager em;
    @Autowired AuthService authService;
    @Autowired PushTokenService pushTokenService;
    @Autowired PushTokenRepository pushTokens;
    @Autowired KeyValueService keyValueService;
    @MockitoBean PasswordEncoder passwordEncoder;
    @MockitoBean JavaMailSender mailSender;
    @MockitoBean JwtUtil jwtUtil;
    @MockitoBean TokenService tokenService;

    private TransactionTemplate tx;
    private Long univId;
    private Long userId;
    private String email;

    @BeforeEach
    void setUp() {
        tx = new TransactionTemplate(transactionManager);
        tx.executeWithoutResult(status -> {
            String unique = String.valueOf(System.nanoTime());
            University univ = new University(null, "시험대", unique + ".ac.kr");
            em.persist(univ);
            univId = univ.getUnivId();
            email = "rl" + unique + "@t.ac.kr";
            User user = User.builder().univ(univ).email(email).nickname("rl" + unique).password("enc")
                    .notificationSetting(NotificationSetting.builder().build()).build();
            em.persist(user);
            userId = user.getId();
        });
    }

    @AfterEach
    void tearDown() {
        tx.executeWithoutResult(status -> {
            em.createNativeQuery("delete from push_token where user_id = :id").setParameter("id", userId).executeUpdate();
            em.createNativeQuery("delete from kv_entry where id like :p or id like :q")
                    .setParameter("p", "%" + email).setParameter("q", "PUSHREG:" + userId).executeUpdate();
            em.createNativeQuery("delete from users where id = :id").setParameter("id", userId).executeUpdate();
            em.createNativeQuery("delete from university where univ_id = :id").setParameter("id", univId).executeUpdate();
        });
    }

    private LoginReqDto login() throws Exception {
        return new ObjectMapper().readValue("{\"email\":\"" + email + "\",\"password\":\"pw\"}", LoginReqDto.class);
    }

    private PushTokenRegisterReqDto pushDto(String token) throws Exception {
        return new ObjectMapper().readValue("{\"token\":\"" + token + "\",\"platform\":\"ios\"}", PushTokenRegisterReqDto.class);
    }

    // 동시에 10번 틀려도 비밀번호 검사(BCrypt)는 정확히 5번만 돌고 나머지는 잠금(429)으로 거절된다.
    @Test
    void 동시_로그인_10건_중_정확히_5건만_비밀번호_검사에_들어간다() throws Exception {
        AtomicInteger matches = new AtomicInteger();
        when(passwordEncoder.matches(anyString(), anyString())).thenAnswer(invocation -> {
            matches.incrementAndGet();
            Thread.sleep(300); // BCrypt 가 도는 시간 — 이 동안 다른 요청이 끼어든다
            return false;
        });

        int threads = 10;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<ErrorCode>> results = new ArrayList<>();
        try {
            for (int i = 0; i < threads; i++) {
                String ip = "203.0.113." + i;
                results.add(pool.submit(() -> {
                    ready.countDown();
                    go.await();
                    try {
                        authService.tryLogin(login(), new MockHttpServletResponse(), ip);
                        return null;
                    } catch (CustomException e) {
                        return e.getErrorCode();
                    }
                }));
            }
            ready.await();
            go.countDown();

            int wrong = 0;
            int locked = 0;
            for (Future<ErrorCode> f : results) {
                ErrorCode code = f.get(60, TimeUnit.SECONDS);
                if (code == ErrorCode.INCORRECT_PASSWORD) {
                    wrong++;
                } else if (code == ErrorCode.LOGIN_LOCKED) {
                    locked++;
                }
            }

            assertEquals(5, matches.get(), "비밀번호 검사는 정확히 5번만");
            assertEquals(5, wrong);
            assertEquals(5, locked);
            assertNotNull(keyValueService.getData("LOGINLOCK:" + email));
        } finally {
            pool.shutdownNow();
        }
    }

    // 존재하지 않는 사용자로 등록하다 예외로 끝나도 등록 횟수는 남는다(횟수 세기가 트랜잭션 밖이라 롤백되지 않는다).
    @Test
    void 푸시_토큰_등록이_예외로_끝나도_횟수는_남는다() throws Exception {
        assertThrows(CustomException.class, () -> pushTokenService.register(-1L, pushDto("EX-1")));

        assertNotNull(keyValueService.getData("PUSHREG:-1"));
        tx.executeWithoutResult(status -> em.createNativeQuery("delete from kv_entry where id = 'PUSHREG:-1'").executeUpdate());
    }

    // 실제 DB 에서 6번째 토큰을 등록하면 가장 오래된 1개만 지워진다.
    @Test
    void 푸시_토큰_여섯번째_등록이면_가장_오래된_것이_지워진다() throws Exception {
        String prefix = "T" + System.nanoTime() + "-";
        for (int i = 1; i <= 6; i++) {
            pushTokenService.register(userId, pushDto(prefix + i));
        }

        List<String> left = pushTokens.findAllByUserIdOrderByIdAsc(userId).stream().map(t -> t.getToken()).toList();
        assertEquals(List.of(prefix + 2, prefix + 3, prefix + 4, prefix + 5, prefix + 6), left);
    }
}

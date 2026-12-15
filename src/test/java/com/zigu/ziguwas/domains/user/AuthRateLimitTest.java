package com.zigu.ziguwas.domains.user;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zigu.ziguwas.domains.university.entity.University;
import com.zigu.ziguwas.domains.university.repository.UniversityRepository;
import com.zigu.ziguwas.domains.user.dto.auth.request.EmailReqDto;
import com.zigu.ziguwas.domains.user.dto.auth.request.LoginReqDto;
import com.zigu.ziguwas.domains.user.dto.auth.request.PasswordResetReqDto;
import com.zigu.ziguwas.domains.user.entity.User;
import com.zigu.ziguwas.domains.user.repository.UserRepository;
import com.zigu.ziguwas.domains.user.service.AuthService;
import com.zigu.ziguwas.exception.CustomException;
import com.zigu.ziguwas.exception.ErrorCode;
import com.zigu.ziguwas.kv.MemoryKv;
import com.zigu.ziguwas.kv.RateLimiter;
import com.zigu.ziguwas.security.JwtUtil;
import com.zigu.ziguwas.security.TokenService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** A-05 — 인증 메일 발송(IP 별 1시간 30통·서버 전체 하루 300통)과 로그인(이메일별 5번 잠금·IP 별 틀린 시도 10분 50번) 제한. kv 는 메모리 맵으로 흉내 낸다. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class AuthRateLimitTest {

    @Mock UserRepository userRepository;
    @Mock UniversityRepository universityRepository;
    @Mock JavaMailSender mailSender;
    @Mock PasswordEncoder passwordEncoder;
    @Mock JwtUtil jwtUtil;
    @Mock TokenService tokenService;
    @Spy MemoryKv keyValueService = new MemoryKv();
    @Spy RateLimiter rateLimiter = new RateLimiter(keyValueService);
    @InjectMocks AuthService authService;

    User user;

    @BeforeEach
    void setUp() {
        when(universityRepository.existsByUnivEmail("snu.ac.kr")).thenReturn(true);
        user = User.builder().id(1L).email("a@snu.ac.kr").nickname("a").password("enc")
                .univ(new University(1L, "서울대학교", "snu.ac.kr")).build();
        when(userRepository.findWithUnivByEmail("a@snu.ac.kr")).thenReturn(Optional.of(user));
        when(userRepository.existsByEmail("a@snu.ac.kr")).thenReturn(true);
        when(jwtUtil.createAccessToken(anyString())).thenReturn("access");
        when(jwtUtil.createRefreshToken(anyString())).thenReturn("refresh");
    }

    private EmailReqDto emailDto(String email) throws Exception {
        return new ObjectMapper().readValue("{\"email\":\"" + email + "\"}", EmailReqDto.class);
    }

    private LoginReqDto login(String email) throws Exception {
        return new ObjectMapper().readValue("{\"email\":\"" + email + "\",\"password\":\"pw\"}", LoginReqDto.class);
    }

    private void tryLogin(String email, String ip) throws Exception {
        authService.tryLogin(login(email), new MockHttpServletResponse(), ip);
    }

    private ErrorCode errorOf(org.junit.jupiter.api.function.Executable call) {
        return assertThrows(CustomException.class, call).getErrorCode();
    }

    // ---------- 인증 메일 발송 ----------

    @Test
    void 같은_IP_는_1시간에_30통까지_31번째는_429() throws Exception {
        // 회원가입 인증 메일은 가입 안 된 주소여야 한다
        when(userRepository.existsByEmail(anyString())).thenReturn(false);
        for (int i = 0; i < 30; i++) {
            authService.emailCodeSend(emailDto("u" + i + "@snu.ac.kr"), "203.0.113.7");
        }

        CustomException e = assertThrows(CustomException.class,
                () -> authService.emailCodeSend(emailDto("u30@snu.ac.kr"), "203.0.113.7"));

        assertEquals(ErrorCode.TOO_MANY_REQUESTS, e.getErrorCode());
        assertEquals(429, e.getErrorCode().getStatus());
        verify(mailSender, times(30)).send(any(SimpleMailMessage.class));

        // 메일이 안 나간 요청의 재발송 대기는 풀려 있다(한도가 풀리면 바로 다시 요청할 수 있다)
        assertNull(keyValueService.getData("VERIFYCOOL:u30@snu.ac.kr"));

        // 다른 IP 는 영향 없다
        assertDoesNotThrow(() -> authService.emailCodeSend(emailDto("u30@snu.ac.kr"), "203.0.113.8"));
    }

    @Test
    void 가입_인증과_비밀번호_재설정_메일은_같은_IP_한도를_나눠_쓴다() throws Exception {
        for (int i = 0; i < 15; i++) {
            when(userRepository.existsByEmail("n" + i + "@snu.ac.kr")).thenReturn(false);
            when(userRepository.existsByEmail("r" + i + "@snu.ac.kr")).thenReturn(true);
            authService.emailCodeSend(emailDto("n" + i + "@snu.ac.kr"), "203.0.113.7");
            authService.passwordResetEmailSend(emailDto("r" + i + "@snu.ac.kr"), "203.0.113.7");
        }

        assertEquals(ErrorCode.TOO_MANY_REQUESTS,
                errorOf(() -> authService.passwordResetEmailSend(emailDto("a@snu.ac.kr"), "203.0.113.7")));
        verify(mailSender, times(30)).send(any(SimpleMailMessage.class));
    }

    @Test
    void 서버_전체_하루_300통을_넘으면_429_메일은_나가지_않는다() throws Exception {
        when(userRepository.existsByEmail(anyString())).thenReturn(false);
        keyValueService.setDataExpire("MAILDAY", "300:" + System.currentTimeMillis(), 1000);

        CustomException e = assertThrows(CustomException.class,
                () -> authService.emailCodeSend(emailDto("a@snu.ac.kr"), "203.0.113.7"));

        assertEquals(ErrorCode.EMAIL_DAILY_LIMIT_EXCEEDED, e.getErrorCode());
        assertEquals(429, e.getErrorCode().getStatus());
        verify(mailSender, never()).send(any(SimpleMailMessage.class));
    }

    // ---------- 로그인 ----------

    @Test
    void 실패_5번이면_6번째는_비밀번호를_검사하지_않고_429_LOGIN_LOCKED() throws Exception {
        when(passwordEncoder.matches(anyString(), anyString())).thenReturn(false);

        for (int i = 0; i < 5; i++) {
            assertEquals(ErrorCode.INCORRECT_PASSWORD, errorOf(() -> tryLogin("a@snu.ac.kr", "203.0.113.7")));
        }
        verify(passwordEncoder, times(5)).matches(anyString(), anyString());

        // 이제 맞는 비밀번호여도 잠겨 있고, BCrypt 는 돌지 않는다
        when(passwordEncoder.matches(anyString(), anyString())).thenReturn(true);
        CustomException locked = assertThrows(CustomException.class, () -> tryLogin("a@snu.ac.kr", "203.0.113.7"));
        assertEquals(ErrorCode.LOGIN_LOCKED, locked.getErrorCode());
        assertEquals(429, locked.getErrorCode().getStatus());
        verify(passwordEncoder, times(5)).matches(anyString(), anyString());

        // 다른 IP 에서도 같은 이메일은 잠겨 있고, 다른 이메일은 영향 없다
        assertEquals(ErrorCode.LOGIN_LOCKED, errorOf(() -> tryLogin("a@snu.ac.kr", "198.51.100.1")));
        assertEquals(ErrorCode.USER_NOT_FOUND, errorOf(() -> tryLogin("b@snu.ac.kr", "203.0.113.7")));
    }

    // 비밀번호 찾기(이메일 인증)까지 마치면 로그인 잠금이 풀려 새 비밀번호로 바로 로그인할 수 있다.
    @Test
    void 잠긴_계정은_비밀번호_재설정_뒤_바로_로그인할_수_있다() throws Exception {
        when(passwordEncoder.matches(anyString(), anyString())).thenReturn(false);
        for (int i = 0; i < 5; i++) {
            assertEquals(ErrorCode.INCORRECT_PASSWORD, errorOf(() -> tryLogin("a@snu.ac.kr", "203.0.113.7")));
        }
        assertEquals(ErrorCode.LOGIN_LOCKED, errorOf(() -> tryLogin("a@snu.ac.kr", "203.0.113.7")));

        // 이메일 인증을 마친 상태에서 새 비밀번호로 재설정 (대소문자·공백이 달라도 같은 계정)
        keyValueService.setDataExpire("PWRESETDONE:a@snu.ac.kr", "DONE", 600_000);
        when(userRepository.findByEmail("a@snu.ac.kr")).thenReturn(Optional.of(user));
        when(passwordEncoder.encode(anyString())).thenReturn("new-enc");
        authService.resetPassword(new ObjectMapper().readValue(
                "{\"email\":\" A@snu.ac.kr \",\"newPassword\":\"Zigu123!@#\",\"confirmPassword\":\"Zigu123!@#\"}",
                PasswordResetReqDto.class));

        when(passwordEncoder.matches(anyString(), anyString())).thenReturn(true);
        assertDoesNotThrow(() -> tryLogin("a@snu.ac.kr", "203.0.113.7"));
        // 실패 횟수도 처음부터라 다시 4번 틀려도 잠기지 않는다
        when(passwordEncoder.matches(anyString(), anyString())).thenReturn(false);
        for (int i = 0; i < 4; i++) {
            assertEquals(ErrorCode.INCORRECT_PASSWORD, errorOf(() -> tryLogin("a@snu.ac.kr", "203.0.113.7")));
        }
    }

    // 재설정이 인증 없이 실패하면 잠금은 풀리지 않는다.
    @Test
    void 인증_안_된_재설정은_잠금을_풀지_않는다() throws Exception {
        when(passwordEncoder.matches(anyString(), anyString())).thenReturn(false);
        for (int i = 0; i < 5; i++) {
            errorOf(() -> tryLogin("a@snu.ac.kr", "203.0.113.7"));
        }

        assertEquals(ErrorCode.EMAIL_NOT_VERIFIED, errorOf(() -> authService.resetPassword(new ObjectMapper().readValue(
                "{\"email\":\"a@snu.ac.kr\",\"newPassword\":\"Zigu123!@#\",\"confirmPassword\":\"Zigu123!@#\"}",
                PasswordResetReqDto.class))));
        assertEquals(ErrorCode.LOGIN_LOCKED, errorOf(() -> tryLogin("a@snu.ac.kr", "203.0.113.7")));
    }

    @Test
    void 성공하면_그_이메일의_실패_횟수가_초기화된다() throws Exception {
        when(passwordEncoder.matches(anyString(), anyString())).thenReturn(false);
        for (int i = 0; i < 4; i++) {
            assertEquals(ErrorCode.INCORRECT_PASSWORD, errorOf(() -> tryLogin("a@snu.ac.kr", "203.0.113.7")));
        }

        when(passwordEncoder.matches(anyString(), anyString())).thenReturn(true);
        assertDoesNotThrow(() -> tryLogin("a@snu.ac.kr", "203.0.113.7"));

        // 초기화됐으니 다시 4번 틀려도 잠기지 않는다
        when(passwordEncoder.matches(anyString(), anyString())).thenReturn(false);
        for (int i = 0; i < 4; i++) {
            assertEquals(ErrorCode.INCORRECT_PASSWORD, errorOf(() -> tryLogin("a@snu.ac.kr", "203.0.113.7")));
        }
    }

    @Test
    void 없는_이메일도_실패로_세어_5번_뒤엔_잠긴다() throws Exception {
        for (int i = 0; i < 5; i++) {
            assertEquals(ErrorCode.USER_NOT_FOUND, errorOf(() -> tryLogin("ghost@snu.ac.kr", "203.0.113.7")));
        }
        assertEquals(ErrorCode.LOGIN_LOCKED, errorOf(() -> tryLogin("ghost@snu.ac.kr", "203.0.113.7")));
    }

    @Test
    void 같은_IP_에서_틀린_시도가_10분에_50번이면_429_TOO_MANY_REQUESTS() throws Exception {
        when(passwordEncoder.matches(anyString(), anyString())).thenReturn(false);
        // 이메일마다 잠기지 않게 서로 다른(없는) 이메일로 50번 틀린다
        for (int i = 0; i < 50; i++) {
            String email = "g" + i + "@snu.ac.kr";
            assertEquals(ErrorCode.USER_NOT_FOUND, errorOf(() -> tryLogin(email, "203.0.113.7")));
        }

        assertEquals(ErrorCode.TOO_MANY_REQUESTS, errorOf(() -> tryLogin("a@snu.ac.kr", "203.0.113.7")));
        // 다른 IP 는 영향 없다
        assertEquals(ErrorCode.INCORRECT_PASSWORD, errorOf(() -> tryLogin("a@snu.ac.kr", "203.0.113.8")));
    }

    @Test
    void 성공한_로그인은_IP_한도에_세지_않는다() throws Exception {
        when(passwordEncoder.matches(anyString(), anyString())).thenReturn(true);

        for (int i = 0; i < 120; i++) {
            tryLogin("a@snu.ac.kr", "203.0.113.7");
        }
    }

    @Test
    void 동시에_틀려도_5번_뒤에는_비밀번호_검사가_돌지_않는다() throws Exception {
        when(passwordEncoder.matches(anyString(), anyString())).thenReturn(false);
        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(16);
        try {
            java.util.List<java.util.concurrent.Future<?>> futures = new java.util.ArrayList<>();
            for (int i = 0; i < 20; i++) {
                String ip = "203.0.113." + i; // IP 한도에 걸리지 않게 IP 를 나눈다
                futures.add(pool.submit(() -> {
                    try {
                        tryLogin("a@snu.ac.kr", ip);
                    } catch (Exception ignored) {
                        // 실패(401/429)는 예상된 결과
                    }
                }));
            }
            for (java.util.concurrent.Future<?> f : futures) {
                f.get();
            }
        } finally {
            pool.shutdownNow();
        }

        verify(passwordEncoder, times(5)).matches(anyString(), anyString());
        assertNotNull(keyValueService.getData("LOGINLOCK:a@snu.ac.kr"));
    }
}

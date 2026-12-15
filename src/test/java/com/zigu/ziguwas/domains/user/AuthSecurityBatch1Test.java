package com.zigu.ziguwas.domains.user;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zigu.ziguwas.domains.university.entity.University;
import com.zigu.ziguwas.domains.university.repository.UniversityRepository;
import com.zigu.ziguwas.domains.user.dto.auth.request.EmailVerifyReqDto;
import com.zigu.ziguwas.domains.user.dto.auth.request.LoginReqDto;
import com.zigu.ziguwas.domains.user.dto.auth.request.PassWordUpdateReqDto;
import com.zigu.ziguwas.domains.user.dto.auth.request.PasswordResetReqDto;
import com.zigu.ziguwas.domains.user.dto.auth.request.SignupReqDto;
import com.zigu.ziguwas.domains.user.entity.User;
import com.zigu.ziguwas.domains.user.repository.UserRepository;
import com.zigu.ziguwas.domains.user.service.AuthService;
import com.zigu.ziguwas.exception.CustomException;
import com.zigu.ziguwas.exception.ErrorCode;
import com.zigu.ziguwas.kv.KeyValueService;
import com.zigu.ziguwas.kv.RateLimiter;
import com.zigu.ziguwas.security.JwtUtil;
import com.zigu.ziguwas.security.TokenService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 보안 묶음 1: 인증 완료 상태는 인증코드와 다른 key (A-02) · 가입 사진 URL 무시 (B-02) · 비밀번호 변경 때 로그인 무효화 (A-04) · 쿠키 SameSite (A-03). */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class AuthSecurityBatch1Test {

    @Mock UserRepository userRepository;
    @Mock UniversityRepository universityRepository;
    @Mock KeyValueService keyValueService;
    @Mock RateLimiter rateLimiter; // 로그인·메일 횟수 제한은 AuthRateLimitTest 에서 본다 (mock 은 횟수 0 으로 답해 제한에 걸리지 않는다)
    @Mock PasswordEncoder passwordEncoder;
    @Mock JwtUtil jwtUtil;
    @Mock TokenService tokenService;
    @Mock org.springframework.mail.javamail.JavaMailSender mailSender;
    @InjectMocks AuthService authService;

    Map<String, String> redis = new ConcurrentHashMap<>();
    ObjectMapper mapper = new ObjectMapper();
    University snu = new University(1L, "서울대학교", "snu.ac.kr");

    @BeforeEach
    void setUp() {
        when(keyValueService.getData(anyString())).thenAnswer(i -> redis.get(i.<String>getArgument(0)));
        doAnswer(i -> redis.put(i.getArgument(0), i.getArgument(1)))
                .when(keyValueService).setDataExpire(anyString(), anyString(), anyLong());
        doAnswer(i -> redis.remove(i.<String>getArgument(0))).when(keyValueService).deleteData(anyString());
        when(universityRepository.existsByUnivEmail("snu.ac.kr")).thenReturn(true);
        when(universityRepository.findByUnivEmail("snu.ac.kr")).thenReturn(Optional.of(snu));
        when(passwordEncoder.encode(anyString())).thenReturn("enc");
        when(userRepository.save(any(User.class))).thenAnswer(i -> i.getArgument(0));
    }

    private EmailVerifyReqDto verifyDto(String email, String code) throws Exception {
        return mapper.readValue("{\"email\":\"" + email + "\",\"code\":\"" + code + "\"}", EmailVerifyReqDto.class);
    }

    private SignupReqDto signupDto(String email, String profileImageUrl) throws Exception {
        return mapper.readValue("{\"email\":\"" + email + "\",\"nickname\":\"홍길동\",\"studentNumber\":\"20261234\","
                + "\"password\":\"Zigu123!@#\",\"profileImageUrl\":\"" + profileImageUrl + "\",\"termsAgreed\":true}", SignupReqDto.class);
    }

    private PasswordResetReqDto resetDto(String email) throws Exception {
        return mapper.readValue("{\"email\":\"" + email + "\",\"newPassword\":\"Zigu123!@#\",\"confirmPassword\":\"Zigu123!@#\"}",
                PasswordResetReqDto.class);
    }

    // ---- A-02: code "DONE" ----

    @Test
    void 가입_인증이_끝난_뒤에는_code_DONE_으로_통과하거나_연장할_수_없다() throws Exception {
        redis.put("a@snu.ac.kr", "123456");
        authService.emailVerification(verifyDto("a@snu.ac.kr", "123456"));

        // 인증코드는 지워지고, 완료 표시는 다른 key 에 있다
        assertNull(redis.get("a@snu.ac.kr"));
        assertEquals("DONE", redis.get("SIGNUPDONE:a@snu.ac.kr"));
        verify(keyValueService).setDataExpire("SIGNUPDONE:a@snu.ac.kr", "DONE", 600_000L);

        // 다시 "DONE" 을 보내도 코드가 없으니 거절, 완료 표시도 건드리지 않는다
        CustomException e = assertThrows(CustomException.class, () -> authService.emailVerification(verifyDto("a@snu.ac.kr", "DONE")));
        assertEquals(ErrorCode.VERIFY_CODE_NOT_FOUND, e.getErrorCode());
        verify(keyValueService).setDataExpire(anyString(), anyString(), anyLong()); // 처음 인증 때 한 번뿐
    }

    @Test
    void 새_인증코드가_있어도_code_DONE_은_오답() throws Exception {
        redis.put("a@snu.ac.kr", "123456");

        CustomException e = assertThrows(CustomException.class, () -> authService.emailVerification(verifyDto("a@snu.ac.kr", "DONE")));

        assertEquals(ErrorCode.VERIFY_CODE_NOT_MATCHED, e.getErrorCode());
        assertNull(redis.get("SIGNUPDONE:a@snu.ac.kr"));
    }

    @Test
    void 재설정_인증이_끝난_뒤에도_code_DONE_은_거절되고_완료_표시는_5분() throws Exception {
        redis.put("PWRESET:a@snu.ac.kr", "654321");
        authService.passwordResetEmailVerify(verifyDto("a@snu.ac.kr", "654321"));

        assertNull(redis.get("PWRESET:a@snu.ac.kr"));
        assertEquals("DONE", redis.get("PWRESETDONE:a@snu.ac.kr"));
        verify(keyValueService).setDataExpire("PWRESETDONE:a@snu.ac.kr", "DONE", 300_000L);

        CustomException e = assertThrows(CustomException.class, () -> authService.passwordResetEmailVerify(verifyDto("a@snu.ac.kr", "DONE")));
        assertEquals(ErrorCode.VERIFY_CODE_NOT_FOUND, e.getErrorCode());
    }

    @Test
    void 인증코드_key_에_DONE_이_있어도_가입과_재설정은_인증_안_된_것으로_본다() throws Exception {
        redis.put("a@snu.ac.kr", "DONE");
        redis.put("PWRESET:a@snu.ac.kr", "DONE");

        assertEquals(ErrorCode.EMAIL_NOT_VERIFIED,
                assertThrows(CustomException.class, () -> authService.signUp(signupDto("a@snu.ac.kr", "x"))).getErrorCode());
        assertEquals(ErrorCode.EMAIL_NOT_VERIFIED,
                assertThrows(CustomException.class, () -> authService.resetPassword(resetDto("a@snu.ac.kr"))).getErrorCode());
    }

    // ---- B-02: 가입 사진 URL ----

    @Test
    void 가입할_때_받은_사진_URL_은_저장하지_않는다() throws Exception {
        redis.put("SIGNUPDONE:a@snu.ac.kr", "DONE");

        authService.signUp(signupDto("a@snu.ac.kr", "https://other-bucket.s3.amazonaws.com/victim.png"));

        ArgumentCaptor<User> saved = ArgumentCaptor.forClass(User.class);
        verify(userRepository).save(saved.capture());
        assertNull(saved.getValue().getProfilePhotoUrl());
        assertNull(redis.get("SIGNUPDONE:a@snu.ac.kr")); // 한 번 쓰면 완료 표시도 사라진다
    }

    // ---- A-04: 비밀번호 바뀌면 refresh 토큰 삭제 ----

    @Test
    void 비밀번호를_재설정하면_refresh_토큰이_지워진다() throws Exception {
        redis.put("PWRESETDONE:a@snu.ac.kr", "DONE");
        User user = User.builder().id(5L).email("a@snu.ac.kr").nickname("a").password("old").univ(snu).build();
        when(userRepository.findByEmail("a@snu.ac.kr")).thenReturn(Optional.of(user));

        authService.resetPassword(resetDto("A@snu.ac.kr"));

        verify(tokenService).deleteRefreshToken(5L);
        assertNull(redis.get("PWRESETDONE:a@snu.ac.kr"));
    }

    @Test
    void 인증_안_된_재설정은_refresh_토큰을_건드리지_않는다() throws Exception {
        assertThrows(CustomException.class, () -> authService.resetPassword(resetDto("a@snu.ac.kr")));

        verify(tokenService, never()).deleteRefreshToken(anyLong());
    }

    @Test
    void 비밀번호를_변경하면_refresh_토큰이_지워진다() {
        User user = User.builder().id(5L).email("a@snu.ac.kr").nickname("a").password("old").univ(snu).build();
        when(userRepository.findById(5L)).thenReturn(Optional.of(user));
        when(passwordEncoder.matches("oldPw1!", "old")).thenReturn(true);
        when(passwordEncoder.matches("newPw1!aa", "old")).thenReturn(false);

        authService.updatePassword(5L, PassWordUpdateReqDto.builder()
                .oldPassword("oldPw1!").newPassword("newPw1!aa").confirmPassword("newPw1!aa").build());

        verify(tokenService).deleteRefreshToken(5L);
    }

    @Test
    void 기존_비밀번호가_틀리면_refresh_토큰은_그대로() {
        User user = User.builder().id(5L).email("a@snu.ac.kr").nickname("a").password("old").univ(snu).build();
        when(userRepository.findById(5L)).thenReturn(Optional.of(user));
        when(passwordEncoder.matches(anyString(), eq("old"))).thenReturn(false);

        assertThrows(CustomException.class, () -> authService.updatePassword(5L, PassWordUpdateReqDto.builder()
                .oldPassword("bad").newPassword("newPw1!aa").confirmPassword("newPw1!aa").build()));

        verify(tokenService, never()).deleteRefreshToken(anyLong());
    }

    // ---- 로그인: 재설정 완료 표시 철회 · 쿠키 SameSite ----

    @Test
    void 로그인하면_재설정_코드와_완료_표시를_모두_지우고_쿠키는_SameSite_Lax() throws Exception {
        redis.put("PWRESETDONE:a@snu.ac.kr", "DONE");
        User user = User.builder().id(1L).email("a@snu.ac.kr").nickname("a").password("enc").univ(snu).build();
        when(userRepository.findWithUnivByEmail("a@snu.ac.kr")).thenReturn(Optional.of(user));
        when(passwordEncoder.matches(anyString(), anyString())).thenReturn(true);
        when(jwtUtil.createAccessToken(anyString())).thenReturn("access");
        when(jwtUtil.createRefreshToken(anyString())).thenReturn("refresh");
        LoginReqDto login = mapper.readValue("{\"email\":\"a@snu.ac.kr\",\"password\":\"Zigu123!@#\"}", LoginReqDto.class);
        MockHttpServletResponse res = new MockHttpServletResponse();

        authService.tryLogin(login, res, "1.1.1.1");

        assertNull(redis.get("PWRESETDONE:a@snu.ac.kr"));
        var cookies = res.getHeaders(HttpHeaders.SET_COOKIE);
        assertTrue(cookies.stream().anyMatch(c -> c.startsWith("refreshToken=") && c.contains("SameSite=Lax") && c.contains("HttpOnly")), cookies.toString());
        assertTrue(cookies.stream().filter(c -> c.startsWith("accessToken=")).allMatch(c -> c.contains("SameSite=Lax")), cookies.toString());
    }

    // 재발급 응답의 쿠키도 같은 속성이어야 로그인 때 정한 SameSite 가 덮어써지지 않는다.
    @Test
    void 토큰을_재발급해도_쿠키는_SameSite_Lax() {
        User user = User.builder().id(1L).email("a@snu.ac.kr").nickname("a").password("enc").univ(snu).build();
        when(jwtUtil.extractRefreshTokenFromCookie(any())).thenReturn("old-refresh");
        when(jwtUtil.isRefreshToken("old-refresh")).thenReturn(true);
        when(jwtUtil.getEmailFromToken("old-refresh")).thenReturn("a@snu.ac.kr");
        when(userRepository.findByEmail("a@snu.ac.kr")).thenReturn(Optional.of(user));
        when(tokenService.getRefreshToken(1L)).thenReturn("old-refresh");
        when(jwtUtil.createAccessToken(anyString())).thenReturn("new-access");
        when(jwtUtil.createRefreshToken(anyString())).thenReturn("new-refresh");
        MockHttpServletResponse res = new MockHttpServletResponse();

        authService.reissueToken(new org.springframework.mock.web.MockHttpServletRequest(), res);

        var cookies = res.getHeaders(HttpHeaders.SET_COOKIE);
        assertTrue(cookies.stream().anyMatch(c -> c.startsWith("refreshToken=new-refresh") && c.contains("SameSite=Lax") && c.contains("HttpOnly")), cookies.toString());
        assertTrue(cookies.stream().anyMatch(c -> c.startsWith("accessToken=new-access") && c.contains("SameSite=Lax")), cookies.toString());
    }
}

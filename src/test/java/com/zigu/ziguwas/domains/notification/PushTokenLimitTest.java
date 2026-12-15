package com.zigu.ziguwas.domains.notification;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zigu.ziguwas.domains.notification.dto.request.NotificationSettingReqDto;
import com.zigu.ziguwas.domains.notification.dto.request.PushTokenRegisterReqDto;
import com.zigu.ziguwas.domains.notification.entity.PushPlatform;
import com.zigu.ziguwas.domains.notification.entity.PushToken;
import com.zigu.ziguwas.domains.notification.repository.NotificationRepository;
import com.zigu.ziguwas.domains.notification.repository.PushTokenRepository;
import com.zigu.ziguwas.domains.notification.service.NotificationService;
import com.zigu.ziguwas.domains.notification.service.PushNotificationService;
import com.zigu.ziguwas.domains.notification.service.PushTokenService;
import com.zigu.ziguwas.domains.chat.repository.ChatParticipantRepository;
import com.zigu.ziguwas.domains.user.entity.NotificationSetting;
import com.zigu.ziguwas.domains.user.entity.User;
import com.zigu.ziguwas.domains.user.repository.UserRepository;
import com.zigu.ziguwas.exception.CustomException;
import com.zigu.ziguwas.exception.ErrorCode;
import com.zigu.ziguwas.kv.MemoryKv;
import com.zigu.ziguwas.kv.RateLimiter;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;
import org.springframework.transaction.support.TransactionOperations;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** A-16·B-13 — 푸시 토큰은 사용자당 5개(넘으면 가장 오래된 것 삭제), 남의 토큰을 가져오면 기록하고 횟수를 제한, 알림 설정은 보낸 칸만 바꾼다. */
class PushTokenLimitTest {

    PushTokenRepository tokens = mock(PushTokenRepository.class);
    UserRepository users = mock(UserRepository.class);
    MemoryKv kv = new MemoryKv();
    PushTokenService service = new PushTokenService(tokens, users, new RateLimiter(kv), TransactionOperations.withoutTransaction());

    User me = User.builder().id(1L).email("me@t.ac.kr").build();
    User other = User.builder().id(2L).email("other@t.ac.kr").build();

    @BeforeEach
    void setUp() {
        when(users.findById(1L)).thenReturn(Optional.of(me));
    }

    private PushTokenRegisterReqDto dto(String token) throws Exception {
        return new ObjectMapper().readValue("{\"token\":\"" + token + "\",\"platform\":\"ios\"}", PushTokenRegisterReqDto.class);
    }

    // 스프링이 요청 본문을 읽는 것과 같은 설정(생성자 파라미터 이름 모듈 포함)
    private ObjectMapper springJson() {
        return Jackson2ObjectMapperBuilder.json().build();
    }

    private PushToken token(long id, User owner, String value) {
        return PushToken.builder().id(id).user(owner).token(value).platform(PushPlatform.IOS).build();
    }

    // 이미 5개를 가진 사용자가 6번째를 등록하면 가장 오래된 1개만 지워진다.
    @Test
    void 여섯번째_등록이면_가장_오래된_토큰을_지운다() throws Exception {
        List<PushToken> mine = new ArrayList<>();
        for (int i = 1; i <= 6; i++) {
            mine.add(token(i, me, "T" + i)); // 6번이 방금 등록한 것
        }
        when(tokens.findByToken("T6")).thenReturn(Optional.empty());
        when(tokens.findAllByUserIdOrderByIdAsc(1L)).thenReturn(mine);

        service.register(1L, dto("T6"));

        verify(tokens, times(1)).delete(mine.get(0));
        verify(tokens, times(1)).delete(any(PushToken.class));
    }

    @Test
    void 다섯개_이하면_지우지_않는다() throws Exception {
        List<PushToken> mine = List.of(token(1, me, "T1"), token(2, me, "T2"), token(3, me, "T3"), token(4, me, "T4"), token(5, me, "T5"));
        when(tokens.findByToken("T5")).thenReturn(Optional.of(mine.get(4)));
        when(tokens.findAllByUserIdOrderByIdAsc(1L)).thenReturn(mine);

        service.register(1L, dto("T5"));

        verify(tokens, never()).delete(any(PushToken.class));
    }

    // 오래된 id 의 토큰을 다시 등록한 경우, 방금 등록한 그 토큰은 지우지 않고 그다음으로 오래된 것을 지운다.
    @Test
    void 방금_다시_등록한_토큰은_오래됐어도_지우지_않는다() throws Exception {
        List<PushToken> mine = new ArrayList<>();
        for (int i = 1; i <= 6; i++) {
            mine.add(token(i, me, "T" + i));
        }
        when(tokens.findByToken("T1")).thenReturn(Optional.of(mine.get(0)));
        when(tokens.findAllByUserIdOrderByIdAsc(1L)).thenReturn(mine);

        service.register(1L, dto("T1"));

        verify(tokens, never()).delete(mine.get(0));
        verify(tokens, times(1)).delete(mine.get(1));
    }

    // 다른 사용자가 쓰던 토큰은 새 사용자로 넘어간다(공용 기기 재로그인). 넘어간 뒤 새 주인의 상한도 센다.
    @Test
    void 남이_쓰던_토큰은_새_주인으로_넘어간다() throws Exception {
        PushToken theirs = token(10, other, "SHARED");
        when(tokens.findByToken("SHARED")).thenReturn(Optional.of(theirs));
        when(tokens.findAllByUserIdOrderByIdAsc(1L)).thenReturn(List.of(theirs));

        service.register(1L, dto("SHARED"));

        assertEquals(1L, theirs.getUser().getId());
        verify(tokens, never()).save(any());
    }

    // 등록 호출은 사용자당 1시간에 20번까지 — 남의 토큰을 찍어서 넣어 보는 시도를 막는다.
    @Test
    void 등록_호출이_1시간_20번을_넘으면_429() throws Exception {
        when(tokens.findByToken(any())).thenReturn(Optional.empty());
        when(tokens.findAllByUserIdOrderByIdAsc(1L)).thenReturn(List.of());
        for (int i = 0; i < 20; i++) {
            service.register(1L, dto("T" + i));
        }

        CustomException e = assertThrows(CustomException.class, () -> service.register(1L, dto("T21")));

        assertEquals(ErrorCode.TOO_MANY_REQUESTS, e.getErrorCode());
        assertEquals(429, e.getErrorCode().getStatus());
    }

    @Test
    void 토큰_길이는_255자까지() throws Exception {
        Validator validator = Validation.buildDefaultValidatorFactory().getValidator();

        assertTrue(validator.validate(dto("x".repeat(255))).isEmpty());
        assertFalse(validator.validate(dto("x".repeat(256))).isEmpty());
    }

    // B-13 뒷부분 — PATCH /settings 에 보낸 칸만 바뀌고, 보내지 않은 칸은 그대로다.
    @Test
    void 알림_설정은_보낸_칸만_바꾼다() throws Exception {
        UserRepository userRepository = mock(UserRepository.class);
        User user = User.builder().id(1L).email("me@t.ac.kr").notificationSetting(NotificationSetting.builder().build()).build();
        // 기본값: 채팅 true · 거래 true · 마케팅 false
        when(userRepository.findById(1L)).thenReturn(Optional.of(user));
        NotificationService notifications = new NotificationService(mock(NotificationRepository.class), userRepository,
                mock(ChatParticipantRepository.class), mock(PushNotificationService.class));

        var res = notifications.updateNotificationSettings(1L,
                springJson().readValue("{\"marketingNotiEnabled\":true}", NotificationSettingReqDto.class));

        assertTrue(res.isChatNotiEnabled());
        assertTrue(res.isTradeNotiEnabled());
        assertTrue(res.isMarketingNotiEnabled());

        var res2 = notifications.updateNotificationSettings(1L,
                springJson().readValue("{\"chatNotiEnabled\":false}", NotificationSettingReqDto.class));

        assertFalse(res2.isChatNotiEnabled());
        assertTrue(res2.isTradeNotiEnabled());
        assertTrue(res2.isMarketingNotiEnabled());
    }
}

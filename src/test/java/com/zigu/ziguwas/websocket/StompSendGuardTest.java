package com.zigu.ziguwas.websocket;

import com.zigu.ziguwas.domains.chat.repository.ChatParticipantRepository;
import com.zigu.ziguwas.domains.user.repository.UserRepository;
import com.zigu.ziguwas.exception.CustomException;
import com.zigu.ziguwas.exception.ErrorCode;
import com.zigu.ziguwas.kv.KeyValueService;
import com.zigu.ziguwas.security.JwtUtil;
import org.junit.jupiter.api.Test;
import org.springframework.messaging.Message;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.MessageBuilder;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;

/** A-01·B-01: 클라이언트가 /sub 으로 직접 SEND 해 채팅을 위조하는 것을 막는다. */
class StompSendGuardTest {

    StompHandler stompHandler = new StompHandler(mock(JwtUtil.class), mock(UserRepository.class),
            mock(ChatParticipantRepository.class), mock(KeyValueService.class),
            new ChatDeliveryInterceptor(mock(ChatParticipantRepository.class)));

    private Message<?> send(String destination, boolean loggedIn) {
        StompHeaderAccessor acc = StompHeaderAccessor.create(StompCommand.SEND);
        acc.setDestination(destination);
        Map<String, Object> session = new HashMap<>();
        if (loggedIn) {
            session.put(StompHandler.SESSION_USER_ID, 7L);
        }
        acc.setSessionAttributes(session);
        acc.setSessionId("s1");
        return MessageBuilder.createMessage(new byte[0], acc.getMessageHeaders());
    }

    @Test
    void sub_으로_직접_SEND_하면_거부() {
        for (String dest : new String[]{"/sub/chat/room/room1", "/sub/chat/room/room1/", "/sub/**", "/sub/chat/roo?/room1"}) {
            CustomException e = assertThrows(CustomException.class, () -> stompHandler.preSend(send(dest, true), null), dest);
            assertEquals(ErrorCode.UNAUTHORIZED_ACCESS, e.getErrorCode());
        }
    }

    @Test
    void pub_채팅_주소는_통과() {
        assertDoesNotThrow(() -> stompHandler.preSend(send("/pub/chat/v1/chatrooms/room-1_A", true), null));
    }

    @Test
    void pub_이어도_정해진_형식이_아니면_거부() {
        String[] bad = {"/pub/chat/v1/chatrooms/", "/pub/chat/v1/chatrooms/a/b", "/pub/chat/v1/chatrooms/a*",
                "/pub/chat/v1/chatrooms/a?", "/pub/other", "/pub/../sub/chat/room/room1", "/chat/v1/chatrooms/room1", ""};
        for (String dest : bad) {
            CustomException e = assertThrows(CustomException.class, () -> stompHandler.preSend(send(dest, true), null), dest);
            assertEquals(ErrorCode.UNAUTHORIZED_ACCESS, e.getErrorCode());
        }
    }

    @Test
    void 목적지가_없으면_거부() {
        assertThrows(CustomException.class, () -> stompHandler.preSend(send(null, true), null));
    }

    @Test
    void 세션에_사용자가_없으면_pub_이어도_거부() {
        CustomException e = assertThrows(CustomException.class,
                () -> stompHandler.preSend(send("/pub/chat/v1/chatrooms/room1", false), null));
        assertEquals(ErrorCode.USER_NOT_FOUND, e.getErrorCode());
    }

    @Test
    void 세션_속성_자체가_없어도_거부() {
        StompHeaderAccessor acc = StompHeaderAccessor.create(StompCommand.SEND);
        acc.setDestination("/pub/chat/v1/chatrooms/room1");
        Message<?> msg = MessageBuilder.createMessage(new byte[0], acc.getMessageHeaders());

        assertThrows(CustomException.class, () -> stompHandler.preSend(msg, null));
    }
}

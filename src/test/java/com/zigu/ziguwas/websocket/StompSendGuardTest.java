package com.zigu.ziguwas.websocket;

import com.zigu.ziguwas.domains.chat.repository.ChatParticipantRepository;
import com.zigu.ziguwas.domains.user.repository.UserRepository;
import com.zigu.ziguwas.exception.CustomException;
import com.zigu.ziguwas.exception.ErrorCode;
import com.zigu.ziguwas.kv.KeyValueService;
import com.zigu.ziguwas.security.JwtUtil;
import org.junit.jupiter.api.Test;
import org.springframework.messaging.Message;
import org.springframework.messaging.simp.SimpMessageType;
import org.springframework.messaging.simp.broker.SimpleBrokerMessageHandler;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompDecoder;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ExecutorSubscribableChannel;
import org.springframework.messaging.support.MessageBuilder;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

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

    // ---- 클라이언트가 SEND 대신 다른 프레임 이름으로 우회하는 경우 ----

    private Message<?> frame(StompCommand command, String destination, boolean loggedIn) {
        StompHeaderAccessor acc = StompHeaderAccessor.create(command);
        acc.setDestination(destination);
        Map<String, Object> session = new HashMap<>();
        if (loggedIn) {
            session.put(StompHandler.SESSION_USER_ID, 7L);
        }
        acc.setSessionAttributes(session);
        acc.setSessionId("s1");
        return MessageBuilder.createMessage(new byte[0], acc.getMessageHeaders());
    }

    // 클라이언트가 보낸 MESSAGE 프레임(서버가 구독자에게 보내는 프레임 모양)은 어떤 목적지든 거부한다.
    @Test
    void 클라이언트발_MESSAGE_프레임은_로그인했어도_거부() {
        for (String dest : new String[]{"/sub/chat/room/room1", "/pub/chat/v1/chatrooms/room1"}) {
            CustomException e = assertThrows(CustomException.class,
                    () -> stompHandler.preSend(frame(StompCommand.MESSAGE, dest, true), null), dest);
            assertEquals(ErrorCode.UNAUTHORIZED_ACCESS, e.getErrorCode());
            // 로그인하지 않았으면 그 앞에서 거부된다
            assertThrows(CustomException.class, () -> stompHandler.preSend(frame(StompCommand.MESSAGE, dest, false), null), dest);
        }
    }

    // STOMP 1.2 의 CONNECT 동의어 프레임도 CONNECT 와 같이 토큰을 검사한다(토큰 없으면 거부).
    @Test
    void STOMP_프레임도_토큰_없으면_거부() {
        CustomException e = assertThrows(CustomException.class,
                () -> stompHandler.preSend(frame(StompCommand.STOMP, null, false), null));

        assertEquals(ErrorCode.TOKEN_NOT_FOUND, e.getErrorCode());
    }

    // 연결 전(세션에 사용자 없음)에는 CONNECT·하트비트·DISCONNECT 말고는 아무 프레임도 통과하지 못한다.
    @Test
    void 연결하지_않은_세션은_그_밖의_프레임을_모두_거부() {
        for (StompCommand c : new StompCommand[]{StompCommand.UNSUBSCRIBE, StompCommand.ACK, StompCommand.NACK,
                StompCommand.BEGIN, StompCommand.COMMIT, StompCommand.ABORT, StompCommand.CONNECTED,
                StompCommand.RECEIPT, StompCommand.ERROR}) {
            CustomException e = assertThrows(CustomException.class, () -> stompHandler.preSend(frame(c, null, false), null), c.name());
            assertEquals(ErrorCode.USER_NOT_FOUND, e.getErrorCode(), c.name());
        }
    }

    // 앱이 쓰는 흐름(구독 해제·연결 종료·하트비트)은 그대로 통과한다.
    @Test
    void 구독해제_연결종료_하트비트는_통과() {
        assertDoesNotThrow(() -> stompHandler.preSend(frame(StompCommand.UNSUBSCRIBE, null, true), null));
        assertDoesNotThrow(() -> stompHandler.preSend(frame(StompCommand.DISCONNECT, null, true), null));
        // 연결이 실패하거나 끊긴 뒤 서버가 안으로 넣는 DISCONNECT 는 세션 사용자가 없어도 통과해야 정리가 된다
        assertDoesNotThrow(() -> stompHandler.preSend(frame(StompCommand.DISCONNECT, null, false), null));

        StompHeaderAccessor heartbeat = StompHeaderAccessor.createForHeartbeat();
        heartbeat.setSessionId("s1");
        Message<?> hb = MessageBuilder.createMessage(new byte[0], heartbeat.getMessageHeaders());
        assertEquals(SimpMessageType.HEARTBEAT, StompHeaderAccessor.wrap(hb).getMessageType());
        assertDoesNotThrow(() -> stompHandler.preSend(hb, null));
    }

    @Test
    void 구독은_로그인한_세션만() {
        CustomException e = assertThrows(CustomException.class,
                () -> stompHandler.preSend(frame(StompCommand.SUBSCRIBE, "/sub/chat/room/room1", false), null));

        assertEquals(ErrorCode.USER_NOT_FOUND, e.getErrorCode());
    }

    // ---- 실제 프레임 바이트를 해석해 브로커까지 보내 본다 (리뷰 재현) ----

    private List<Message<byte[]>> decode(String raw) {
        return new StompDecoder().decode(ByteBuffer.wrap(raw.getBytes(StandardCharsets.UTF_8)));
    }

    private Message<?> withSession(Message<?> decoded, String sessionId, boolean loggedIn) {
        StompHeaderAccessor acc = StompHeaderAccessor.wrap(decoded);
        acc.setSessionId(sessionId);
        Map<String, Object> session = new HashMap<>();
        if (loggedIn) {
            session.put(StompHandler.SESSION_USER_ID, 9L);
        }
        acc.setSessionAttributes(session);
        acc.setLeaveMutable(true);
        return MessageBuilder.createMessage(decoded.getPayload(), acc.getMessageHeaders());
    }

    /** 구독자(피해자) 한 명이 /sub/chat/room/room1 을 구독 중인 브로커. 구독자에게 나간 프레임이 sent 에 쌓인다. */
    private final List<Message<?>> sent = new ArrayList<>();

    private ExecutorSubscribableChannel brokerWithVictim() {
        ChatParticipantRepository participants = mock(ChatParticipantRepository.class);
        when(participants.existsByChatRoomIdAndUserIdAndLeftAtIsNull(anyString(), any())).thenReturn(true);
        StompHandler handler = new StompHandler(mock(JwtUtil.class), mock(UserRepository.class), participants,
                mock(KeyValueService.class), new ChatDeliveryInterceptor(mock(ChatParticipantRepository.class)));

        ExecutorSubscribableChannel inbound = new ExecutorSubscribableChannel();
        ExecutorSubscribableChannel outbound = new ExecutorSubscribableChannel();
        ExecutorSubscribableChannel brokerChannel = new ExecutorSubscribableChannel();
        outbound.subscribe(sent::add);
        SimpleBrokerMessageHandler broker = new SimpleBrokerMessageHandler(inbound, outbound, brokerChannel, List.of("/sub"));
        broker.start();
        inbound.subscribe(broker);
        inbound.addInterceptor(handler);

        Message<?> subscribe = withSession(decode("SUBSCRIBE\nid:sub-0\ndestination:/sub/chat/room/room1\n\n\0").get(0), "victim-session", true);
        inbound.send(subscribe);
        sent.clear();
        return inbound;
    }

    @Test
    void MESSAGE_프레임을_보내_구독자에게_위조_메시지를_뿌릴_수_없다() {
        ExecutorSubscribableChannel inbound = brokerWithVictim();
        String forged = "MESSAGE\ndestination:/sub/chat/room/room1\ncontent-type:application/json\n\n{\"message\":\"위조\"}\0";

        for (boolean loggedIn : new boolean[]{false, true}) {
            assertThrows(Exception.class, () -> inbound.send(withSession(decode(forged).get(0), "attacker-session", loggedIn)));
        }

        assertEquals(0, sent.size());
    }

    @Test
    void SEND_프레임으로_sub_에_직접_보내도_구독자에게_가지_않는다() {
        ExecutorSubscribableChannel inbound = brokerWithVictim();
        String forged = "SEND\ndestination:/sub/chat/room/room1\ncontent-type:application/json\n\n{\"message\":\"위조\"}\0";

        assertThrows(Exception.class, () -> inbound.send(withSession(decode(forged).get(0), "attacker-session", true)));

        assertEquals(0, sent.size());
    }

    @Test
    void 무인증_STOMP_프레임은_브로커에_연결되지_못한다() {
        ExecutorSubscribableChannel inbound = brokerWithVictim();

        assertThrows(Exception.class, () -> inbound.send(withSession(
                decode("STOMP\naccept-version:1.2\nhost:localhost\n\n\0").get(0), "attacker-session", false)));

        assertEquals(0, sent.size()); // CONNECTED 응답이 나가지 않음
    }
}

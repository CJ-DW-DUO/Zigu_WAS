package com.zigu.ziguwas.domains.chat.listener;

import com.zigu.ziguwas.domains.block.repository.BlockRepository;
import com.zigu.ziguwas.domains.chat.dto.ChatSendInfoDto;
import com.zigu.ziguwas.domains.chat.entity.ChatMessage;
import com.zigu.ziguwas.domains.chat.entity.ChatParticipant;
import com.zigu.ziguwas.domains.chat.entity.ChatRoom;
import com.zigu.ziguwas.domains.chat.repository.ChatMessageRepository;
import com.zigu.ziguwas.domains.chat.repository.ChatParticipantRepository;
import com.zigu.ziguwas.domains.chat.repository.ChatRoomRepository;
import com.zigu.ziguwas.domains.item.entity.Item;
import com.zigu.ziguwas.domains.trade.entity.Trade;
import com.zigu.ziguwas.domains.trade.entity.TradeStatus;
import com.zigu.ziguwas.domains.trade.event.TradeChangedEvent;
import com.zigu.ziguwas.domains.trade.event.TradeChangedEvent.Type;
import com.zigu.ziguwas.domains.trade.repository.TradeRepository;
import com.zigu.ziguwas.domains.user.entity.User;
import com.zigu.ziguwas.domains.user.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Configuration;
import org.springframework.messaging.MessageDeliveryException;
import org.springframework.messaging.simp.SimpMessageSendingOperations;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** 거래 시스템 메시지 리스너 검증. 저장소는 모두 목킹한다. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class TradeChatMessageListenerTest {

    @Mock TradeRepository tradeRepository;
    @Mock ChatRoomRepository chatRoomRepository;
    @Mock ChatMessageRepository chatMessageRepository;
    @Mock ChatParticipantRepository chatParticipantRepository;
    @Mock UserRepository userRepository;
    @Mock BlockRepository blockRepository;
    @Mock ApplicationEventPublisher eventPublisher;
    @Mock SimpMessageSendingOperations messagingTemplate;
    @InjectMocks TradeChatMessageListener listener;

    User renter = User.builder().id(10L).nickname("빌려준이").build();
    User rentee = User.builder().id(20L).nickname("빌린이").build();
    ChatRoom room = ChatRoom.builder().id("room1").itemId(1L).requesterId(20L).build();
    // 2026-03-10T06:00 UTC = 한국 시간 3월 10일(화) 오후 3:00
    Trade trade = Trade.builder().id(100L).item(Item.builder().id(1L).build()).renter(renter).rentee(rentee)
            .tradeStatus(TradeStatus.SCHEDULED)
            .tradeStdate(LocalDate.of(2026, 3, 10)).tradeEndate(LocalDate.of(2026, 3, 11))
            .appointmentAt(LocalDateTime.of(2026, 3, 10, 6, 0)).appointmentPlace("학생회관 앞")
            .cancelReason("ITEM_CONDITION_MISMATCH")
            .build();

    @BeforeEach
    void setUp() {
        when(tradeRepository.findById(100L)).thenReturn(Optional.of(trade));
        when(chatRoomRepository.findByItemIdAndRequesterId(1L, 20L)).thenReturn(Optional.of(room));
        when(userRepository.findById(10L)).thenReturn(Optional.of(renter));
        when(userRepository.findById(20L)).thenReturn(Optional.of(rentee));
        when(chatMessageRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
    }

    private ChatSendInfoDto saveAndCapture(Type type, Long actorUserId) {
        listener.saveSystemMessage(new TradeChangedEvent(100L, type, actorUserId));
        ArgumentCaptor<Object> published = ArgumentCaptor.forClass(Object.class);
        verify(eventPublisher, org.mockito.Mockito.atLeastOnce()).publishEvent(published.capture());
        // 발행 타입은 리스너의 private record 라 리플렉션으로 내용을 꺼낸다.
        return ReflectionTestUtils.invokeMethod(published.getValue(), "payload");
    }

    private void assertMessage(Type type, Long actorUserId, String messageType, String text) {
        ChatSendInfoDto sent = saveAndCapture(type, actorUserId);
        assertEquals(messageType, sent.getMessageType(), type.name());
        assertEquals(text, sent.getMessage(), type.name());
        assertEquals(100L, sent.getTradeId());
        assertNull(sent.getSenderId());
        assertNull(sent.getSenderNickname());
    }

    @Test
    void 종류별_문구와_messageType_그리고_한국시간_표기() {
        assertMessage(Type.ACCEPTED, 10L, "TRADE_ACCEPTED", "거래가 수락됐어요. 약속 카드에서 시간을 정해 주세요.");
        assertMessage(Type.REJECTED, 10L, "TRADE_REJECTED", "신청이 거절됐어요.");
        assertMessage(Type.REJECTED, null, "TRADE_REJECTED", "응답이 없어 신청이 닫혔어요.");
        assertMessage(Type.WITHDRAWN, 20L, "TRADE_WITHDRAWN", "빌린이님이 신청을 철회했어요.");
        assertMessage(Type.APPOINTMENT_SET, 10L, "TRADE_APPOINTMENT", "약속이 확정됐어요 · 3월 10일(화) 오후 3:00 · 학생회관 앞");
        assertMessage(Type.APPOINTMENT_CHANGED, 10L, "TRADE_APPOINTMENT", "약속이 바뀌었어요 · 3월 10일(화) 오후 3:00 · 학생회관 앞");
        assertMessage(Type.HANDED_OVER, 10L, "TRADE_HANDED_OVER", "물건 전달 완료 · 대여가 시작됐어요. 반납일 3월 11일");
        assertMessage(Type.CANCELED, 10L, "TRADE_CANCELED", "빌려준이님이 거래를 취소했어요 · 사유: 물건 상태가 설명과 달라요");
        assertMessage(Type.NOT_PROCEEDED, null, "TRADE_NOT_PROCEEDED", "물건 전달 기록 없이 반납일이 지나 '거래 미진행'으로 끝났어요.");
        assertMessage(Type.RETURN_REPORTED, 20L, "TRADE_RETURN_REPORTED", "빌린이님이 반납했어요 · 24시간 안에 확인이 없으면 자동으로 반납 완료돼요.");
        assertMessage(Type.RETURN_DISPUTED, 10L, "TRADE_RETURN_DISPUTED", "빌려준이님이 아직 물건을 받지 못했어요. 반납이 다시 '대여 중'으로 돌아갔어요.");
        assertMessage(Type.RETURNED, 10L, "TRADE_RETURNED", "반납이 확인됐어요. 거래가 끝났어요.");
        assertMessage(Type.RETURNED, null, "TRADE_RETURNED", "반납 신고 후 24시간이 지나 자동으로 반납 완료됐어요.");

        // 채팅 알림(CHAT)은 만들지 않는다 — 발행한 것은 전송용 내부 이벤트 13건뿐이고, 전송 DTO 를 그대로 발행하지 않는다.
        verify(eventPublisher, times(13)).publishEvent(any(Object.class));
        verify(eventPublisher, never()).publishEvent(any(ChatSendInfoDto.class));
    }

    // UTC 저녁은 한국 시간으로 다음 날이 된다. 장소가 없으면 시각만 적는다.
    @Test
    void 날짜가_넘어가는_약속은_한국_날짜로_적고_장소가_없으면_생략() {
        trade = Trade.builder().id(100L).item(trade.getItem()).renter(renter).rentee(rentee)
                .appointmentAt(LocalDateTime.of(2026, 3, 10, 16, 0)).build();
        when(tradeRepository.findById(100L)).thenReturn(Optional.of(trade));

        assertEquals("약속이 확정됐어요 · 3월 11일(수) 오전 1:00", saveAndCapture(Type.APPOINTMENT_SET, 10L).getMessage());
    }

    @Test
    void 채팅방이_없으면_만들지_않고_건너뛴다() {
        when(chatRoomRepository.findByItemIdAndRequesterId(1L, 20L)).thenReturn(Optional.empty());

        listener.saveSystemMessage(new TradeChangedEvent(100L, Type.ACCEPTED, 10L));

        verify(chatRoomRepository, never()).save(any());
        verify(chatRoomRepository, never()).saveAndFlush(any());
        verifyNoInteractions(chatMessageRepository, chatParticipantRepository, eventPublisher, messagingTemplate);
    }

    @Test
    void 차단_관계면_저장_전송_재참여_재개방_모두_건너뛴다() {
        when(blockRepository.existsBlockBetween(10L, 20L)).thenReturn(true);
        room.close(LocalDateTime.now());

        listener.saveSystemMessage(new TradeChangedEvent(100L, Type.CANCELED, 10L));

        assertNotNull(room.getClosedAt());
        verify(chatRoomRepository, never()).save(any());
        verifyNoInteractions(chatMessageRepository, chatParticipantRepository, eventPublisher, messagingTemplate);
    }

    // 요청글 거래의 채팅방 요청자는 제안한 사람(renter)이다.
    @Test
    void 요청글_거래는_제안한_사람의_채팅방을_찾는다() {
        trade = Trade.builder().id(100L).item(trade.getItem()).renter(renter).rentee(rentee).proposedByRenter(true).build();
        when(tradeRepository.findById(100L)).thenReturn(Optional.of(trade));

        listener.saveSystemMessage(new TradeChangedEvent(100L, Type.ACCEPTED, 20L));

        verify(chatRoomRepository).findByItemIdAndRequesterId(1L, 10L);
    }

    @Test
    void 나간_참여자는_다시_참여시키고_폐쇄된_방은_다시_연다() {
        ChatParticipant left = ChatParticipant.builder().chatRoomId("room1").userId(10L).build();
        left.leave(LocalDateTime.now().minusDays(1));
        ChatParticipant stayed = ChatParticipant.builder().chatRoomId("room1").userId(20L).build();
        when(chatParticipantRepository.findAllByChatRoomId("room1")).thenReturn(List.of(left, stayed));
        room.close(LocalDateTime.now());

        listener.saveSystemMessage(new TradeChangedEvent(100L, Type.ACCEPTED, 20L));

        assertNull(left.getLeftAt());
        assertNotNull(left.getVisibleFrom()); // 나가기 전 대화는 계속 숨긴다
        verify(chatParticipantRepository, times(1)).save(left);
        verify(chatParticipantRepository, never()).save(stayed);
        assertNull(room.getClosedAt());
        verify(chatRoomRepository).save(room);
    }

    // 실제 트랜잭션 이벤트 단계로 확인: 저장은 커밋 직전, 전송은 커밋 뒤, 롤백이면 둘 다 없음.
    @Test
    void 커밋_전에는_전송하지_않고_롤백이면_저장도_전송도_없다() {
        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext()) {
            context.register(TransactionConfig.class);
            context.registerBean(TradeChatMessageListener.class, () -> new TradeChatMessageListener(tradeRepository,
                    chatRoomRepository, chatMessageRepository, chatParticipantRepository, userRepository,
                    blockRepository, context, messagingTemplate));
            context.refresh();
            TransactionTemplate tx = new TransactionTemplate(new NoDbTransactionManager());
            when(chatMessageRepository.save(any())).thenAnswer(invocation -> {
                verifyNoInteractions(messagingTemplate);
                return invocation.getArgument(0);
            });

            tx.executeWithoutResult(status -> {
                context.publishEvent(new TradeChangedEvent(100L, Type.ACCEPTED, 10L));
                status.setRollbackOnly();
            });
            verifyNoInteractions(chatMessageRepository, messagingTemplate);

            tx.executeWithoutResult(status -> {
                context.publishEvent(new TradeChangedEvent(100L, Type.ACCEPTED, 10L));
                verifyNoInteractions(chatMessageRepository, messagingTemplate);
            });
            verify(chatMessageRepository, times(1)).save(any(ChatMessage.class));
            verify(messagingTemplate, times(1)).convertAndSend(eq("/sub/chat/room/room1"), any(Object.class));
        }
    }

    @Test
    void 전송이_실패해도_예외를_밖으로_던지지_않는다() {
        doThrow(new MessageDeliveryException("브로커 오류"))
                .when(messagingTemplate).convertAndSend(eq("/sub/chat/room/room1"), any(Object.class));
        listener.saveSystemMessage(new TradeChangedEvent(100L, Type.ACCEPTED, 10L));
        ArgumentCaptor<Object> published = ArgumentCaptor.forClass(Object.class);
        verify(eventPublisher).publishEvent(published.capture());

        assertDoesNotThrow(() -> ReflectionTestUtils.invokeMethod(listener, "sendSystemMessage", published.getValue()));

        verify(messagingTemplate).convertAndSend(eq("/sub/chat/room/room1"), any(Object.class));
    }

    @Configuration
    @EnableTransactionManagement
    static class TransactionConfig {
    }

    static class NoDbTransactionManager extends AbstractPlatformTransactionManager {
        @Override
        protected Object doGetTransaction() {
            return new Object();
        }

        @Override
        protected void doBegin(Object transaction, TransactionDefinition definition) {
        }

        @Override
        protected void doCommit(DefaultTransactionStatus status) {
        }

        @Override
        protected void doRollback(DefaultTransactionStatus status) {
        }
    }
}

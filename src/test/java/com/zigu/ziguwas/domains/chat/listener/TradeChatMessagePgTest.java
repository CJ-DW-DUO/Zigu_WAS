package com.zigu.ziguwas.domains.chat.listener;

import com.zigu.ziguwas.S3.S3Service;
import com.zigu.ziguwas.domains.chat.dto.ChatSendInfoDto;
import com.zigu.ziguwas.domains.chat.dto.response.ChatRoomItemAndTradeInfoResDto;
import com.zigu.ziguwas.domains.chat.entity.ChatParticipant;
import com.zigu.ziguwas.domains.chat.entity.ChatRoom;
import com.zigu.ziguwas.domains.chat.repository.ChatMessageRepository;
import com.zigu.ziguwas.domains.chat.repository.ChatParticipantRepository;
import com.zigu.ziguwas.domains.chat.repository.ChatRoomRepository;
import com.zigu.ziguwas.domains.chat.service.ChatService;
import com.zigu.ziguwas.domains.item.entity.Item;
import com.zigu.ziguwas.domains.item.entity.ItemCategory;
import com.zigu.ziguwas.domains.item.entity.PostType;
import com.zigu.ziguwas.domains.trade.entity.Trade;
import com.zigu.ziguwas.domains.trade.entity.TradeStatus;
import com.zigu.ziguwas.domains.trade.event.TradeChangedEvent;
import com.zigu.ziguwas.domains.trade.repository.TradeRepository;
import com.zigu.ziguwas.domains.trade.service.ItemBlockService;
import com.zigu.ziguwas.domains.trade.service.TradeService;
import com.zigu.ziguwas.domains.university.entity.University;
import com.zigu.ziguwas.domains.user.entity.NotificationSetting;
import com.zigu.ziguwas.domains.user.entity.User;
import com.zigu.ziguwas.security.CustomUserDetails;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Import;
import org.springframework.messaging.simp.SimpMessageSendingOperations;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

/**
 * 거래 시스템 메시지 검증 — 실제 PostgreSQL 에 붙어(env 가드) 거래와 같이 커밋·롤백되는지 확인한다.
 * 커밋을 실제로 해야 해서 테스트 트랜잭션을 끄고, 만든 행은 테스트가 끝날 때 직접 지운다.
 * 실행: ZIGU_VERIFY_STEP=tradeflow ./gradlew test --tests '*TradeChatMessagePgTest'
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@EnabledIfEnvironmentVariable(named = "ZIGU_VERIFY_STEP", matches = "tradeflow")
@Import({TradeChatMessageListener.class, TradeService.class, ItemBlockService.class, ChatService.class})
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class TradeChatMessagePgTest {

    @Autowired PlatformTransactionManager transactionManager;
    @Autowired ApplicationEventPublisher eventPublisher;
    @Autowired EntityManager em;
    @Autowired TradeRepository trades;
    @Autowired ChatRoomRepository rooms;
    @Autowired ChatParticipantRepository participants;
    @Autowired ChatMessageRepository messages;
    @Autowired TradeService tradeService;
    @Autowired ChatService chatService;
    @MockitoBean SimpMessageSendingOperations messagingTemplate;
    @MockitoBean S3Service s3Service;

    private TransactionTemplate tx;
    private Long tradeId;
    private String roomId;
    private Long univId;
    private User owner;

    @BeforeEach
    void setUp() {
        tx = new TransactionTemplate(transactionManager);
        tx.executeWithoutResult(status -> {
            String unique = String.valueOf(System.nanoTime());
            University univ = new University(null, "시험대", unique + ".ac.kr");
            em.persist(univ);
            univId = univ.getUnivId();
            User renter = user(univ, "renter" + unique);
            User rentee = user(univ, "rentee" + unique);
            owner = renter;
            Item item = Item.builder().user(renter).title("우산").category(ItemCategory.ELECTRONICS)
                    .description("시험").dayPerPrice(1000L).postType(PostType.SUPPLY).build();
            em.persist(item);
            Trade trade = Trade.builder().item(item).renter(renter).rentee(rentee).dayPerPrice(1000L).period(1L)
                    .tradeStatus(TradeStatus.REQUESTED).tradeStdate(LocalDate.now().plusDays(1))
                    .tradeEndate(LocalDate.now().plusDays(1)).tradeReqdate(LocalDate.now()).build();
            tradeId = trades.save(trade).getId();
            roomId = rooms.save(ChatRoom.builder().itemId(item.getId()).requesterId(rentee.getId()).build()).getId();
            participants.save(ChatParticipant.builder().chatRoomId(roomId).userId(renter.getId()).build());
            participants.save(ChatParticipant.builder().chatRoomId(roomId).userId(rentee.getId()).build());
        });
    }

    // 다른 실DB 테스트의 조회에 섞이지 않게 지운다. (물건·회원은 소프트 딜리트라 SQL 로 지운다)
    @AfterEach
    void tearDown() {
        tx.executeWithoutResult(status -> {
            messages.deleteAllByChatRoomId(roomId);
            participants.deleteAllByChatRoomId(roomId);
            rooms.deleteById(roomId);
            em.createNativeQuery("delete from trade where trade_id = :id").setParameter("id", tradeId).executeUpdate();
            for (String sql : new String[]{
                    "delete from item where user_id in (select id from users where univ_id = :id)",
                    "delete from users where univ_id = :id",
                    "delete from university where univ_id = :id"}) {
                em.createNativeQuery(sql).setParameter("id", univId).executeUpdate();
            }
        });
    }

    private User user(University univ, String name) {
        User user = User.builder().univ(univ).email(name + "@t.ac.kr").nickname(name).password("x")
                .notificationSetting(NotificationSetting.builder().build()).build();
        em.persist(user);
        return user;
    }

    // PR① 2단계의 수락과 같은 모양 — 거래 트랜잭션 안에서 상태를 바꾸고 이벤트를 발행한다.
    private void accept() {
        Trade trade = trades.findByIdForUpdate(tradeId).orElseThrow();
        trade.updateStatus(TradeStatus.ACCEPTED);
        eventPublisher.publishEvent(new TradeChangedEvent(tradeId, TradeChangedEvent.Type.ACCEPTED, trade.getRenter().getId()));
    }

    @Test
    void 수락이_커밋되면_TRADE_ACCEPTED_1행_sender_null_그리고_커밋_뒤_전송() {
        tx.executeWithoutResult(status -> {
            accept();
            verifyNoInteractions(messagingTemplate);
        });

        assertEquals(1, messages.countByChatRoomId(roomId));
        assertEquals(1L, count("select count(*) from chat_message where chat_room_id = :room"
                + " and message_type = 'TRADE_ACCEPTED' and sender_id is null and trade_id is not null"));
        assertNull(messages.findFirstByChatRoomIdAndTimestampAfterOrderByTimestampDesc(roomId, LocalDateTime.of(1970, 1, 1, 0, 0))
                .orElseThrow().getSenderId());
        assertSentAcceptedMessage();
    }

    // 이벤트를 직접 발행하지 않고, 수락 API 가 부르는 서비스 메서드를 한 번 호출한다.
    @Test
    void 수락_서비스를_한번_부르면_TRADE_ACCEPTED_1행() {
        CustomUserDetails details = new CustomUserDetails(owner);
        assertEquals(List.of("ACCEPT", "REJECT"), chatService.getChatroomItemAndTradeInfo(details, roomId).getMyActions());

        tradeService.offerResponse(details, tradeId, true);

        assertEquals(1, messages.countByChatRoomId(roomId));
        assertEquals(1L, count("select count(*) from chat_message where chat_room_id = :room"
                + " and message_type = 'TRADE_ACCEPTED' and sender_id is null"));
        assertSentAcceptedMessage();
        ChatRoomItemAndTradeInfoResDto card = chatService.getChatroomItemAndTradeInfo(details, roomId);
        assertEquals("ACCEPTED", card.getTradeStatus());
        assertEquals(List.of("SET_APPOINTMENT", "HAND_OVER", "CANCEL"), card.getMyActions());
    }

    // 메시지를 INSERT 까지 한 뒤 커밋이 실패해도 메시지는 남지 않고 전송도 없다.
    @Test
    void 거래가_롤백되면_메시지도_없고_전송도_없다() {
        assertThrows(IllegalStateException.class, () -> tx.executeWithoutResult(status -> {
            accept();
            // 리스너의 커밋 전 저장보다 뒤에 등록돼, 저장을 DB 에 반영한 다음 실패시킨다.
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void beforeCommit(boolean readOnly) {
                    em.flush();
                    assertEquals(1L, count("select count(*) from chat_message where chat_room_id = :room"));
                    throw new IllegalStateException("커밋 실패");
                }
            });
        }));

        assertEquals(0, messages.countByChatRoomId(roomId));
        assertEquals(TradeStatus.REQUESTED, trades.findById(tradeId).orElseThrow().getTradeStatus());
        verifyNoInteractions(messagingTemplate);
    }

    // 커밋 뒤에 실제로 전송한 내용
    private void assertSentAcceptedMessage() {
        ArgumentCaptor<ChatSendInfoDto> sent = ArgumentCaptor.forClass(ChatSendInfoDto.class);
        verify(messagingTemplate).convertAndSend(eq("/sub/chat/room/" + roomId), sent.capture());
        assertNotNull(sent.getValue().getMessageId());
        assertNull(sent.getValue().getSenderId());
        assertEquals("TRADE_ACCEPTED", sent.getValue().getMessageType());
        assertEquals(tradeId, sent.getValue().getTradeId());
    }

    private long count(String sql) {
        return tx.execute(status -> ((Number) em.createNativeQuery(sql).setParameter("room", roomId).getSingleResult()).longValue());
    }
}

package com.zigu.ziguwas.domains.chat.listener;

import com.zigu.ziguwas.config.Kst;
import com.zigu.ziguwas.domains.block.repository.BlockRepository;
import com.zigu.ziguwas.domains.chat.dto.ChatSendInfoDto;
import com.zigu.ziguwas.domains.chat.entity.ChatMessage;
import com.zigu.ziguwas.domains.chat.entity.ChatParticipant;
import com.zigu.ziguwas.domains.chat.entity.ChatRoom;
import com.zigu.ziguwas.domains.chat.repository.ChatMessageRepository;
import com.zigu.ziguwas.domains.chat.repository.ChatParticipantRepository;
import com.zigu.ziguwas.domains.chat.repository.ChatRoomRepository;
import com.zigu.ziguwas.domains.trade.entity.Trade;
import com.zigu.ziguwas.domains.trade.entity.TradeCancelReason;
import com.zigu.ziguwas.domains.trade.event.TradeChangedEvent;
import com.zigu.ziguwas.domains.trade.repository.TradeRepository;
import com.zigu.ziguwas.domains.user.entity.User;
import com.zigu.ziguwas.domains.user.repository.UserRepository;
import com.zigu.ziguwas.exception.CustomException;
import com.zigu.ziguwas.exception.ErrorCode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.messaging.simp.SimpMessageSendingOperations;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/**
 * 거래가 바뀔 때마다 그 거래의 채팅방에 시스템 메시지(보낸 사람 없음)를 남깁니다.
 *
 * 저장은 커밋 전에 해서 거래 변경과 함께 커밋되거나 함께 취소되고,
 * 실시간 전송은 커밋 뒤에 해서 롤백된 거래의 메시지가 화면에만 뜨지 않게 합니다.
 * 채팅 알림(CHAT)은 만들지 않습니다. 같은 사건의 거래 알림이 따로 나갑니다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class TradeChatMessageListener {

    private static final DateTimeFormatter APPOINTMENT_FORMAT = DateTimeFormatter.ofPattern("M월 d일(E) a h:mm", Locale.KOREAN);
    private static final DateTimeFormatter DATE_FORMAT = DateTimeFormatter.ofPattern("M월 d일", Locale.KOREAN);

    private final TradeRepository tradeRepository;
    private final ChatRoomRepository chatRoomRepository;
    private final ChatMessageRepository chatMessageRepository;
    private final ChatParticipantRepository chatParticipantRepository;
    private final UserRepository userRepository;
    private final BlockRepository blockRepository;
    private final ApplicationEventPublisher eventPublisher;
    private final SimpMessageSendingOperations messagingTemplate;

    /**
     * 거래 트랜잭션 안에서 시스템 메시지를 저장합니다.
     * 채팅방이 없거나 두 사람 사이에 차단이 있으면 아무것도 하지 않고 건너뜁니다.
     *
     * @param event 거래 변경 이벤트
     */
    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    public void saveSystemMessage(TradeChangedEvent event) {

        Trade trade = tradeRepository.findById(event.tradeId())
                .orElseThrow(() -> new CustomException(ErrorCode.TRADE_NOT_FOUND));

        // 채팅방의 요청자는 글쓴이가 아닌 쪽, 곧 거래를 신청(제안)한 사람이다.
        ChatRoom room = chatRoomRepository
                .findByItemIdAndRequesterId(trade.getItem().getId(), trade.getApplicant().getId())
                .orElse(null);
        if (room == null) {
            return;
        }

        // 어느 한쪽이라도 차단했으면 메시지도 남기지 않고 나간 방을 되살리지도 않는다. 거래 알림은 거래 쪽에서 따로 나간다.
        if (blockRepository.existsBlockBetween(trade.getRenter().getId(), trade.getRentee().getId())) {
            return;
        }

        rejoinAll(room);

        ChatMessage saved = chatMessageRepository.save(ChatMessage.builder()
                .chatRoomId(room.getId())
                .message(content(event, trade))
                // 약속 확정·수정은 같은 종류이고 문구만 다르다.
                .messageType(switch (event.type()) {
                    case APPOINTMENT_SET, APPOINTMENT_CHANGED -> "TRADE_APPOINTMENT";
                    default -> "TRADE_" + event.type().name();
                })
                .tradeId(trade.getId())
                .timestamp(LocalDateTime.now())
                .build());

        // 전송할 내용을 다시 이벤트로 넘겨, 커밋이 끝난 뒤에 보낸다.
        eventPublisher.publishEvent(new SystemMessageSavedEvent(ChatSendInfoDto.builder()
                .messageId(saved.getId())
                .timestamp(saved.getTimestamp().toString())
                .chatRoomId(saved.getChatRoomId())
                .message(saved.getMessage())
                .messageType(saved.getMessageType())
                .tradeId(saved.getTradeId())
                .build()));
    }

    /**
     * 커밋이 끝난 시스템 메시지를 채팅방 구독자에게 보냅니다.
     * 메시지는 이미 저장돼 있어 방에 다시 들어오면 보이므로, 전송 실패는 기록만 합니다.
     *
     * @param event {@link #saveSystemMessage}가 넘긴 메시지
     */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void sendSystemMessage(SystemMessageSavedEvent event) {
        ChatSendInfoDto message = event.payload();
        try {
            messagingTemplate.convertAndSend("/sub/chat/room/" + message.getChatRoomId(), message);
        } catch (Exception e) {
            log.warn("거래 시스템 메시지 전송 실패 - chatRoomId: {}, messageId: {}",
                    message.getChatRoomId(), message.getMessageId(), e);
        }
    }

    // 전송용 DTO 를 그대로 발행하면 다른 코드의 이벤트와 섞일 수 있어, 이 리스너만 쓰는 타입으로 감싼다.
    private record SystemMessageSavedEvent(ChatSendInfoDto payload) {
    }

    // 나간 참여자도 약속 카드를 놓치지 않도록 다시 참여시킨다. 모두 나가 폐쇄된 방은 삭제 대상에서 뺀다.
    private void rejoinAll(ChatRoom room) {
        for (ChatParticipant participant : chatParticipantRepository.findAllByChatRoomId(room.getId())) {
            if (participant.hasLeft()) {
                participant.rejoin();
                chatParticipantRepository.save(participant);
            }
        }
        if (room.isClosed()) {
            room.reopen();
            chatRoomRepository.save(room);
        }
    }

    // 시스템 메시지 문구는 모두 여기에 둔다.
    private String content(TradeChangedEvent event, Trade trade) {
        boolean automatic = event.actorUserId() == null;

        return switch (event.type()) {
            case ACCEPTED -> "거래가 수락됐어요. 약속 카드에서 시간을 정해 주세요.";
            case REJECTED -> automatic ? "응답이 없어 신청이 닫혔어요." : "신청이 거절됐어요.";
            case WITHDRAWN -> nickname(event.actorUserId()) + "님이 신청을 철회했어요.";
            case APPOINTMENT_SET -> "약속이 확정됐어요 · " + appointment(trade);
            case APPOINTMENT_CHANGED -> "약속이 바뀌었어요 · " + appointment(trade);
            case HANDED_OVER -> "물건 전달 완료 · 대여가 시작됐어요. 반납일 " + trade.getTradeEndate().format(DATE_FORMAT);
            case CANCELED -> nickname(event.actorUserId()) + "님이 거래를 취소했어요 · 사유: "
                    + TradeCancelReason.labelOf(trade.getCancelReason());
            case NOT_PROCEEDED -> "물건 전달 기록 없이 반납일이 지나 '거래 미진행'으로 끝났어요.";
            case RETURN_REPORTED -> nickname(event.actorUserId()) + "님이 반납했어요 · 24시간 안에 확인이 없으면 자동으로 반납 완료돼요.";
            case RETURN_DISPUTED -> nickname(event.actorUserId()) + "님이 아직 물건을 받지 못했어요. 반납이 다시 '대여 중'으로 돌아갔어요.";
            case RETURNED -> automatic ? "반납 신고 후 24시간이 지나 자동으로 반납 완료됐어요." : "반납이 확인됐어요. 거래가 끝났어요.";
        };
    }

    private String nickname(Long userId) {
        return userRepository.findById(userId)
                .map(User::getNickname)
                .orElse("탈퇴한 사용자");
    }

    // 약속 시각은 UTC 로 저장돼 있어 한국 시간으로 바꿔 적는다. 장소가 없으면 시각만 적는다.
    private String appointment(Trade trade) {
        String time = trade.getAppointmentAt()
                .atOffset(ZoneOffset.UTC)
                .atZoneSameInstant(Kst.ZONE)
                .format(APPOINTMENT_FORMAT);
        return trade.getAppointmentPlace() == null ? time : time + " · " + trade.getAppointmentPlace();
    }
}

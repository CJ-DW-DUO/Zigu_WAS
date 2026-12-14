package com.zigu.ziguwas.domains.chat.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.Builder;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Entity
// 채팅방 상세조회 : 특정 채팅방의 메시지를 최신순으로 페이징하고, 조회 하한선(visibleFrom) 이후만 걸러내기 위한 인덱스
@Table(
        name = "chat_message",
        indexes = @Index(name = "idx_chat_message_room_ts", columnList = "chat_room_id, timestamp"),
        // 같은 clientMessageId 재전송을 막는 중복 제거 키. client_message_id 가 null 인 행끼리는 PostgreSQL 유니크 제약이 충돌로 보지 않는다
        uniqueConstraints = @UniqueConstraint(name = "uk_chat_message_room_sender_cmid", columnNames = {"chat_room_id", "sender_id", "client_message_id"})
)
@NoArgsConstructor
@AllArgsConstructor
@Getter
@Builder
public class ChatMessage {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private String id;

    // 값 참조(FK 없음) — ponytail: 무결성 사고가 나면 FK(@ManyToOne) 로
    @Column(nullable = false)
    private String chatRoomId;

    // 보낸 사람 ID. 거래 시스템 메시지는 보낸 사람이 없어 null
    private Long senderId;

    // 길이 제한이 없던 Mongo 와 같게 text (기본 varchar(255) 면 255자 넘는 메시지가 저장 실패)
    @Column(columnDefinition = "text")
    private String message;

    @Column(nullable = false)
    private LocalDateTime timestamp;

    // 클라이언트가 보낸 문자열을 그대로 저장하므로 text
    @Column(columnDefinition = "text")
    private String imageUrl;

    // 보낸 사람이 요청에 담은 중복 제거용 식별자(선택, resolveClientMessageId 로 100자 이하만). 없으면 null
    @Column(length = 100)
    private String clientMessageId;

    // null 이면 사람이 보낸 일반 메시지, 시스템 메시지면 "TRADE_ACCEPTED" 같은 코드. enum 칸은 DB CHECK 제약이 생겨 문자열로 둔다
    @Column(length = 30)
    private String messageType;

    // 시스템 메시지가 가리키는 거래 (값 참조, FK 없음)
    private Long tradeId;

}

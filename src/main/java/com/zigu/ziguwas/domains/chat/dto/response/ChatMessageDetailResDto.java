package com.zigu.ziguwas.domains.chat.dto.response;

import lombok.Builder;
import lombok.Data;

@Data
@Builder
public class ChatMessageDetailResDto {

    // 메시지 ID
    private String messageId;

    // 채팅방 ID
    private String chatRoomId;

    // 보낸이 ID
    private Long senderId;

    // 보낸이 이름
    private String senderName;

    // 메시지
    private String message;

    // 보낸 시간
    private String timestamp;

    // 이미지 URL
    private String imageUrl;

    // 시스템 메시지 종류 (일반 메시지면 null). 시스템 메시지는 senderId·senderName 이 null
    private String messageType;

    // 시스템 메시지가 가리키는 거래 ID (일반 메시지면 null)
    private Long tradeId;

}

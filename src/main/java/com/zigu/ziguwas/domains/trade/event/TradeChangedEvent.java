package com.zigu.ziguwas.domains.trade.event;

/**
 * 거래가 바뀌었음을 알리는 도메인 이벤트입니다. 채팅 시스템 메시지가 이 이벤트를 받아 만듭니다.
 *
 * @param tradeId 바뀐 거래
 * @param type 무엇이 바뀌었는지
 * @param actorUserId 누른 사람. 스케줄러가 자동으로 처리했으면 null
 */
public record TradeChangedEvent(
        Long tradeId,
        Type type,
        Long actorUserId
) {

    public enum Type {
        ACCEPTED,
        REJECTED,            // actorUserId 가 null 이면 무응답으로 자동 닫힘
        WITHDRAWN,
        APPOINTMENT_SET,     // 처음 확정
        APPOINTMENT_CHANGED, // 확정한 약속 수정
        HANDED_OVER,
        CANCELED,
        NOT_PROCEEDED,
        RETURN_REPORTED,
        RETURN_DISPUTED,
        RETURNED             // actorUserId 가 null 이면 반납 신고 24시간 뒤 자동 완료
    }
}

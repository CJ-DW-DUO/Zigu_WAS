package com.zigu.ziguwas.domains.trade.entity;

import com.zigu.ziguwas.domains.item.entity.Item;
import com.zigu.ziguwas.domains.item.entity.ItemStatus;
import com.zigu.ziguwas.domains.item.entity.PostType;

import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;

/**
 * 거래 버튼을 "누가, 어느 상태에서" 누를 수 있는지 정한다.
 * API 검증과 채팅 약속 카드의 버튼 목록이 같은 판정을 쓰므로 FE 가 권한 표를 따로 베낄 필요가 없다.
 */
public enum TradeAction {

    ACCEPT,
    REJECT,
    WITHDRAW,
    SET_APPOINTMENT,
    HAND_OVER,
    CANCEL,
    REPORT_RETURN,
    CONFIRM_RETURN,
    DISPUTE_RETURN;

    /** 이 사람이 누를 수 있는 버튼인지 (상태는 보지 않음) */
    public boolean isAllowedUser(Trade trade, Long userId) {
        return switch (this) {
            case ACCEPT, REJECT, SET_APPOINTMENT -> userId.equals(trade.getAuthor().getId());
            case WITHDRAW -> userId.equals(trade.getApplicant().getId());
            case HAND_OVER, CONFIRM_RETURN, DISPUTE_RETURN -> userId.equals(trade.getRenter().getId());
            case REPORT_RETURN -> userId.equals(trade.getRentee().getId());
            case CANCEL -> userId.equals(trade.getRenter().getId()) || userId.equals(trade.getRentee().getId());
        };
    }

    /** 지금 상태에서 누를 수 있는 버튼인지 (누가 누르는지는 보지 않음) */
    public boolean isAllowedState(Trade trade, LocalDate todayKst) {
        TradeStatus status = trade.getTradeStatus();
        return switch (this) {
            // 시작일이 지난 신청은 자동으로 닫히기 전이라도 수락할 수 없다
            case ACCEPT -> status == TradeStatus.REQUESTED && !trade.getTradeStdate().isBefore(todayKst)
                    && !isMatchedDemand(trade.getItem());
            case REJECT, WITHDRAW -> status == TradeStatus.REQUESTED;
            case CANCEL -> TradeStatus.BEFORE_HANDOVER.contains(status);
            // 반납일이 지나면 약속을 정하거나 전달할 수 없다 (취소는 가능)
            case SET_APPOINTMENT, HAND_OVER ->
                    TradeStatus.BEFORE_HANDOVER.contains(status) && !trade.getTradeEndate().isBefore(todayKst);
            case REPORT_RETURN -> status == TradeStatus.IN_PROGRESS && trade.getReturnReportedAt() == null;
            case CONFIRM_RETURN -> status == TradeStatus.IN_PROGRESS;
            case DISPUTE_RETURN -> status == TradeStatus.IN_PROGRESS && trade.getReturnReportedAt() != null;
        };
    }

    // 요청글은 한 번 매칭되면 끝이라, 남은 다른 제안은 수락할 수 없다
    private static boolean isMatchedDemand(Item item) {
        return item != null && item.getPostType() == PostType.DEMAND && item.getItemStatus() != ItemStatus.REGISTERED;
    }

    /** 조회하는 사람이 지금 누를 수 있는 버튼 목록. 거래 당사자가 아니면 빈 목록. */
    public static List<TradeAction> availableTo(Trade trade, Long userId, LocalDate todayKst) {
        return Arrays.stream(values())
                .filter(action -> action.isAllowedUser(trade, userId) && action.isAllowedState(trade, todayKst))
                .toList();
    }
}

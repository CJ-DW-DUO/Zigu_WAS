package com.zigu.ziguwas.domains.trade.entity;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 연체 판정: 반납일 다음 날부터, 반납 신고 중에는 멈춘다. */
class TradeOverdueTest {

    static final LocalDate END = LocalDate.of(2026, 3, 10);

    private Trade trade(TradeStatus status) {
        return Trade.builder().tradeStatus(status).tradeEndate(END).build();
    }

    @Test
    void 반납일_당일은_연체가_아니고_다음_날부터_연체() {
        assertFalse(trade(TradeStatus.IN_PROGRESS).isOverdue(END));
        assertTrue(trade(TradeStatus.IN_PROGRESS).isOverdue(END.plusDays(1)));
    }

    @Test
    void 대여_중이_아니면_연체가_아니다() {
        assertFalse(trade(TradeStatus.ACCEPTED).isOverdue(END.plusDays(1)));
        assertFalse(trade(TradeStatus.RETURNED).isOverdue(END.plusDays(1)));
    }

    @Test
    void 반납했어요를_누르면_멈추고_못_받았어요면_다시_연체() {
        Trade trade = trade(TradeStatus.IN_PROGRESS);

        trade.reportReturn();
        assertFalse(trade.isOverdue(END.plusDays(3)));

        trade.disputeReturn();
        assertTrue(trade.isOverdue(END.plusDays(3)));
    }
}

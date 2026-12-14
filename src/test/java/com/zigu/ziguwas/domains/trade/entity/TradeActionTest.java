package com.zigu.ziguwas.domains.trade.entity;

import com.zigu.ziguwas.domains.item.entity.Item;
import com.zigu.ziguwas.domains.item.entity.ItemStatus;
import com.zigu.ziguwas.domains.item.entity.PostType;
import com.zigu.ziguwas.domains.user.entity.User;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static com.zigu.ziguwas.domains.trade.entity.TradeAction.*;
import static com.zigu.ziguwas.domains.trade.entity.TradeStatus.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** 버튼 목록 표: 역할 × 글 종류 × 상태 전체. */
class TradeActionTest {

    static final LocalDate TODAY = LocalDate.of(2026, 3, 10);

    static User user(long id) {
        User user = mock(User.class);
        when(user.getId()).thenReturn(id);
        return user;
    }

    final User renter = user(1L);
    final User rentee = user(2L);

    private Trade trade(TradeStatus status, boolean proposedByRenter, LocalDate start, LocalDate end) {
        return Trade.builder().renter(renter).rentee(rentee).proposedByRenter(proposedByRenter)
                .tradeStatus(status).tradeStdate(start).tradeEndate(end).build();
    }

    private Trade upcoming(TradeStatus status, boolean proposedByRenter) {
        return trade(status, proposedByRenter, TODAY, TODAY.plusDays(2));
    }

    @Test
    void 역할_글종류_상태별_버튼_목록() {
        // 신청됨: 글쓴이는 수락·거절, 신청자는 철회
        List<TradeAction> author = List.of(ACCEPT, REJECT);
        List<TradeAction> applicant = List.of(WITHDRAW);

        for (boolean demand : new boolean[]{false, true}) {
            // 공급글은 빌려주는 사람이, 요청글은 빌리는 사람이 글쓴이
            long authorId = demand ? 2L : 1L;
            boolean renterIsAuthor = !demand;

            Map<TradeStatus, List<TradeAction>> renterTable = Map.of(
                    REQUESTED, renterIsAuthor ? author : applicant,
                    ACCEPTED, renterIsAuthor ? List.of(SET_APPOINTMENT, HAND_OVER, CANCEL) : List.of(HAND_OVER, CANCEL),
                    SCHEDULED, renterIsAuthor ? List.of(SET_APPOINTMENT, HAND_OVER, CANCEL) : List.of(HAND_OVER, CANCEL),
                    IN_PROGRESS, List.of(CONFIRM_RETURN));
            Map<TradeStatus, List<TradeAction>> renteeTable = Map.of(
                    REQUESTED, renterIsAuthor ? applicant : author,
                    ACCEPTED, renterIsAuthor ? List.of(CANCEL) : List.of(SET_APPOINTMENT, CANCEL),
                    SCHEDULED, renterIsAuthor ? List.of(CANCEL) : List.of(SET_APPOINTMENT, CANCEL),
                    IN_PROGRESS, List.of(REPORT_RETURN));

            for (TradeStatus status : TradeStatus.values()) {
                Trade trade = upcoming(status, demand);
                String where = (demand ? "요청글 " : "공급글 ") + status;
                assertEquals(renterTable.getOrDefault(status, List.of()), availableTo(trade, 1L, TODAY), where + " 빌려주는 사람");
                assertEquals(renteeTable.getOrDefault(status, List.of()), availableTo(trade, 2L, TODAY), where + " 빌리는 사람");
                assertEquals(List.of(), availableTo(trade, 3L, TODAY), where + " 당사자 아님");
            }
            assertEquals(authorId, upcoming(REQUESTED, demand).getAuthor().getId());
        }
    }

    @Test
    void 반납_신고_뒤에는_못_받았어요가_생기고_반납했어요는_없어진다() {
        Trade trade = upcoming(IN_PROGRESS, false);
        trade.reportReturn();

        assertEquals(List.of(CONFIRM_RETURN, DISPUTE_RETURN), availableTo(trade, 1L, TODAY));
        assertEquals(List.of(), availableTo(trade, 2L, TODAY));
    }

    @Test
    void 이미_매칭된_요청글의_다른_제안에는_수락이_없다() {
        Item matched = Item.builder().postType(PostType.DEMAND).itemStatus(ItemStatus.RENTING).build();
        Trade proposal = Trade.builder().item(matched).renter(renter).rentee(rentee).proposedByRenter(true)
                .tradeStatus(REQUESTED).tradeStdate(TODAY).tradeEndate(TODAY).build();

        assertEquals(List.of(REJECT), availableTo(proposal, 2L, TODAY));
    }

    @Test
    void 날짜가_지나면_수락과_전달_완료가_빠진다() {
        Trade requested = trade(REQUESTED, false, TODAY.minusDays(1), TODAY.plusDays(1));
        assertEquals(List.of(REJECT), availableTo(requested, 1L, TODAY));

        Trade lastDay = trade(ACCEPTED, false, TODAY.minusDays(2), TODAY);
        assertEquals(List.of(SET_APPOINTMENT, HAND_OVER, CANCEL), availableTo(lastDay, 1L, TODAY));
        assertEquals(List.of(SET_APPOINTMENT, CANCEL), availableTo(lastDay, 1L, TODAY.plusDays(1)));
    }
}

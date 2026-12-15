package com.zigu.ziguwas.domains.trade.service;

import com.zigu.ziguwas.domains.block.repository.BlockRepository;
import com.zigu.ziguwas.domains.item.entity.Item;
import com.zigu.ziguwas.domains.item.repository.ItemRepository;
import com.zigu.ziguwas.domains.trade.repository.TradeRepository;
import com.zigu.ziguwas.domains.university.entity.University;
import com.zigu.ziguwas.domains.user.entity.User;
import com.zigu.ziguwas.domains.user.repository.UserRepository;
import com.zigu.ziguwas.exception.CustomException;
import com.zigu.ziguwas.exception.ErrorCode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** B-04: 대여 불가 기간 조회는 from~to 가 366일을 넘으면 400(DATE_RANGE_TOO_LONG). 종료일이 더 빠른 경우는 INVALID_DATE_RANGE. */
class BlockRangesLimitTest {

    TradeRepository tradeRepository = mock(TradeRepository.class);
    ItemRepository itemRepository = mock(ItemRepository.class);
    ItemBlockService itemBlockService = mock(ItemBlockService.class);
    TradeService service = new TradeService(tradeRepository, mock(UserRepository.class), itemRepository,
            mock(BlockRepository.class), itemBlockService, mock(ApplicationEventPublisher.class));

    static final LocalDate FROM = LocalDate.of(2026, 12, 1);

    @BeforeEach
    void setUp() {
        University univ = mock(University.class);
        when(univ.getUnivId()).thenReturn(1L);
        User owner = mock(User.class);
        when(owner.getUniv()).thenReturn(univ);
        Item item = mock(Item.class);
        when(item.getUser()).thenReturn(owner);
        when(itemRepository.findById(10L)).thenReturn(Optional.of(item));
        when(tradeRepository.findOverlappingTrades(any(), any(), any(), any())).thenReturn(List.of());
        when(itemBlockService.getOwnerBlockedRanges(any(), any(), any())).thenReturn(List.of());
    }

    @Test
    void 정확히_366일은_조회된다() {
        assertDoesNotThrow(() -> service.getBlockRanges(10L, 1L, FROM, FROM.plusDays(366)));
    }

    @Test
    void 일년을_넘는_기간은_거절하고_차단_일정을_펼치지_않는다() {
        CustomException e = assertThrows(CustomException.class, () -> service.getBlockRanges(10L, 1L, FROM, FROM.plusDays(367)));

        assertEquals(ErrorCode.DATE_RANGE_TOO_LONG, e.getErrorCode());
        verifyNoInteractions(itemBlockService);
    }

    @Test
    void 아주_긴_기간도_거절() {
        CustomException e = assertThrows(CustomException.class,
                () -> service.getBlockRanges(10L, 1L, LocalDate.of(1900, 1, 1), LocalDate.of(9999, 12, 31)));

        assertEquals(ErrorCode.DATE_RANGE_TOO_LONG, e.getErrorCode());
    }

    @Test
    void 시작일만_주고_종료일을_생략하면_기본_90일이라_통과() {
        assertDoesNotThrow(() -> service.getBlockRanges(10L, 1L, FROM, null));
    }

    @Test
    void 종료일이_시작일보다_빠르면_기존처럼_거절() {
        CustomException e = assertThrows(CustomException.class, () -> service.getBlockRanges(10L, 1L, FROM, FROM.minusDays(1)));

        assertEquals(ErrorCode.INVALID_DATE_RANGE, e.getErrorCode());
    }
}

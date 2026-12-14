package com.zigu.ziguwas.domains.trade.scheduler;

import com.zigu.ziguwas.config.Kst;
import com.zigu.ziguwas.domains.notification.entity.NotificationType;
import com.zigu.ziguwas.domains.notification.event.NotificationCreatedEvent;
import com.zigu.ziguwas.domains.trade.entity.Trade;
import com.zigu.ziguwas.domains.trade.entity.TradeStatus;
import com.zigu.ziguwas.domains.trade.repository.TradeRepository;
import com.zigu.ziguwas.domains.trade.service.TradeService;
import com.zigu.ziguwas.domains.user.entity.User;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * 버튼을 누르지 않아 멈춘 거래를 정해진 시각에 정리합니다.
 * - 매일 09:00 : 시작일이 지난 무응답 신청은 거절됨, 반납일이 지나도록 전달이 없는 거래는 거래 미진행
 * - 매시 10분 : 반납 신고 뒤 24시간 동안 확인이 없는 거래는 반납 완료
 *
 * 상태를 바꾸지 않고 알림만 보내는 작업은 TradeReturnReminderScheduler 가 맡습니다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class TradeAutoCloseScheduler {

    private static final int RETURN_CONFIRM_HOURS = 24;

    private final TradeRepository tradeRepository;
    private final TradeService tradeService;
    private final ApplicationEventPublisher eventPublisher;
    private final TransactionTemplate transactionTemplate;

    @Scheduled(cron = "0 0 9 * * *", zone = "Asia/Seoul")
    public void closeExpiredTrades() {
        closeExpiredTrades(Kst.today());
    }

    @Scheduled(cron = "0 10 * * * *", zone = "Asia/Seoul")
    public void completeReportedReturns() {
        // 신고 시각은 UTC 칸이라 KST 가 아니라 서버 시각과 비교한다
        completeReportedReturns(LocalDateTime.now());
    }

    void closeExpiredTrades(LocalDate today) {
        int rejected = processEach(
                tradeRepository.findIdsByStatusInAndStartDateBefore(List.of(TradeStatus.REQUESTED), today),
                tradeId -> tradeService.closeUnansweredRequest(tradeId, today),
                trade -> notify(trade, trade.getApplicant(), NotificationType.RENTAL_REJECT, "신청 자동 종료",
                        "응답이 없어 " + trade.getItem().getTitle() + " 신청이 닫혔어요."));

        int notProceeded = processEach(
                tradeRepository.findIdsByStatusInAndEndDateBefore(TradeStatus.BEFORE_HANDOVER, today),
                tradeId -> tradeService.closeNotProceeded(tradeId, today),
                trade -> notifyBoth(trade, NotificationType.TRADE_CANCELED, "거래 미진행",
                        "물건 전달 기록이 없어 " + trade.getItem().getTitle() + " 거래가 '거래 미진행'으로 끝났어요."));

        log.info("거래 자동 종료 - 무응답 {}건, 미진행 {}건", rejected, notProceeded);
    }

    void completeReportedReturns(LocalDateTime now) {
        LocalDateTime reportedUntil = now.minusHours(RETURN_CONFIRM_HOURS);

        int returned = processEach(
                tradeRepository.findIdsByStatusAndReturnReportedUntil(TradeStatus.IN_PROGRESS, reportedUntil),
                tradeId -> tradeService.completeReportedReturn(tradeId, reportedUntil),
                trade -> notifyBoth(trade, NotificationType.RETURN_COMPLETE, "반납 처리 완료",
                        "반납 신고 후 24시간이 지나 " + trade.getItem().getTitle() + " 반납이 완료됐어요."));

        log.info("반납 신고 자동 완료 {}건", returned);
    }

    /**
     * 거래마다 따로 커밋합니다. 잠금·조건 재확인·상태 변경은 change 가 하고,
     * 실제로 바뀐 거래만 같은 트랜잭션 안에서 알립니다. (LAZY 연관은 트랜잭션 밖에서 읽을 수 없음)
     */
    private int processEach(List<Long> tradeIds, Function<Long, Optional<Trade>> change, Consumer<Trade> notification) {
        int changedCount = 0;
        for (Long tradeId : tradeIds) {
            try {
                Boolean changed = transactionTemplate.execute(status -> {
                    Optional<Trade> trade = change.apply(tradeId);
                    trade.ifPresent(notification);
                    return trade.isPresent();
                });
                if (Boolean.TRUE.equals(changed)) {
                    changedCount++;
                }
            } catch (Exception e) {
                // 한 거래가 실패해도 나머지는 계속한다. 실패한 거래는 롤백돼 다음 실행 때 다시 후보가 된다
                log.error("거래 자동 처리 실패 - tradeId={}", tradeId, e);
            }
        }
        return changedCount;
    }

    private void notifyBoth(Trade trade, NotificationType type, String title, String content) {
        notify(trade, trade.getRenter(), type, title, content);
        notify(trade, trade.getRentee(), type, title, content);
    }

    private void notify(Trade trade, User receiver, NotificationType type, String title, String content) {
        eventPublisher.publishEvent(new NotificationCreatedEvent(
                receiver.getId(),
                type,
                title,
                content,
                trade.getId().toString(),
                trade.getItem().getId(),
                trade.getItem().getTitle()
        ));
    }
}

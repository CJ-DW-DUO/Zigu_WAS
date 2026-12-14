package com.zigu.ziguwas.domains.trade.scheduler;

import com.zigu.ziguwas.config.Kst;
import com.zigu.ziguwas.domains.item.entity.PostType;
import com.zigu.ziguwas.domains.notification.entity.NotificationType;
import com.zigu.ziguwas.domains.notification.event.NotificationCreatedEvent;
import com.zigu.ziguwas.domains.trade.entity.Trade;
import com.zigu.ziguwas.domains.trade.entity.TradeStatus;
import com.zigu.ziguwas.domains.trade.repository.TradeRepository;
import com.zigu.ziguwas.domains.user.entity.User;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.List;
import java.util.function.Function;

/**
 * 반납일이 오늘이거나 이미 지났는데 아직 반납 처리되지 않은 거래를 매일 찾아
 * 임대인/임차인 양쪽에게 반납 알림을 발송합니다.
 *
 * 반납일 당일에는 "반납하는 날이에요", 반납일이 지났다면 "반납 기한 초과" 문구로 나뉩니다.
 * 상태(TradeStatus)를 늘리는 방식이 아니라, IN_PROGRESS 상태이면서
 * 반납예정일(tradeEndate)이 오늘이거나 오늘 이전인 거래를 매일 다시 조회하는 방식이라
 * 실제로 반납 처리(RETURNED)되기 전까지 매일 반복 발송됩니다.
 *
 * 저녁 7시에는 시작일 전달 확인과 반납 전날 안내를 보냅니다.
 * 이 클래스는 알림만 보냅니다. 거래 상태를 바꾸는 작업은 TradeAutoCloseScheduler 가 맡습니다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class TradeReturnReminderScheduler {

    // 앞 거래가 늦어지면 영향을 받는, 아직 물건을 넘겨받기 전인 예약 상태
    private static final List<TradeStatus> WAITING_STATUSES =
            List.of(TradeStatus.REQUESTED, TradeStatus.ACCEPTED, TradeStatus.SCHEDULED);

    private final TradeRepository tradeRepository;
    private final ApplicationEventPublisher eventPublisher;

    /**
     * 매일 오전 9시(KST)에 실행됩니다.
     *
     * 읽기 전용 트랜잭션으로 감싸는 이유: Trade의 item/renter/rentee가
     * 지연로딩(LAZY)이라, 트랜잭션 밖에서 접근하면 LazyInitializationException이 발생합니다.
     */
    @Transactional(readOnly = true)
    @Scheduled(cron = "0 0 9 * * *", zone = "Asia/Seoul")
    public void remindOverdueReturns() {
        remindReturns(Kst.today());
    }

    /**
     * 기준일(today)을 받아 반납 알림을 발행합니다. (스케줄 시각을 기다리지 않고 날짜 경계를 시험할 수 있도록 분리)
     */
    void remindReturns(LocalDate today) {
        // 1. 대여중(IN_PROGRESS)인데 반납예정일이 오늘이거나 이미 지난 거래를 조회
        List<Trade> targetTrades = tradeRepository.findAllByTradeStatusAndTradeEndateLessThanEqual(
                TradeStatus.IN_PROGRESS,
                today
        );

        // 2. 대상 거래마다 반납일 당일인지 지났는지에 따라 임대인/임차인 각각에게 알림 이벤트 발행
        int dueTodayCount = 0;
        int overdueCount = 0;
        for (Trade trade : targetTrades) {
            LocalDate endDate = trade.getTradeEndate();
            if (endDate.isAfter(today) || trade.getReturnReportedAt() != null) {
                // 아직 반납일 전이거나, '반납했어요'를 누르고 확인을 기다리는 거래에는 보내지 않는다
                continue;
            }

            boolean dueToday = endDate.isEqual(today);
            boolean sent = runIsolated(trade, () -> {
                notifyRenter(trade);
                if (dueToday) {
                    notifyRenteeDueToday(trade);
                } else {
                    notifyRenteeOverdue(trade);
                }
            });
            if (sent && dueToday) {
                dueTodayCount++;
            } else if (sent) {
                overdueCount++;
            }

            // 다음 예약자에게는 연체 첫날에만 알린다
            if (endDate.isEqual(today.minusDays(1))) {
                runIsolated(trade, () -> notifyNextReserver(trade, "앞선 대여 반납 지연",
                        // 수락 전(신청됨)에는 사유 취소가 없고 신청 철회만 할 수 있다
                        status -> "앞서 빌린 분이 아직 " + trade.getItem().getTitle() + "을(를) 돌려주지 않았어요. 받기 어렵다면 "
                                + (status == TradeStatus.REQUESTED ? "신청을 철회할 수 있어요." : "'이전 대여 연체' 사유로 취소할 수 있어요.")));
            }
        }

        log.info("반납 알림 발송 완료 - 반납일 당일 {}건, 기한 초과 {}건", dueTodayCount, overdueCount);
    }

    /**
     * 매일 저녁 7시(KST)에 실행됩니다. LAZY 연관을 읽어야 해서 읽기 전용 트랜잭션으로 감쌉니다.
     */
    @Transactional(readOnly = true)
    @Scheduled(cron = "0 0 19 * * *", zone = "Asia/Seoul")
    public void remindEveningNotices() {
        remindEvening(Kst.today());
    }

    void remindEvening(LocalDate today) {
        int handoverCount = 0;
        int dueTomorrowCount = 0;

        // 1. 오늘이 시작일인데 아직 전달 완료가 없는 거래 → 빌려주는 사람에게 확인 요청
        List<Trade> handoverTrades = tradeRepository.findAllByTradeStatusInAndTradeStdate(TradeStatus.BEFORE_HANDOVER, today);
        for (Trade trade : handoverTrades) {
            if (runIsolated(trade, () -> notify(trade, trade.getRenter(), NotificationType.TRADE_HANDOVER_CHECK, "물건 전달 확인",
                    "오늘 " + trade.getItem().getTitle() + "을(를) 전달하셨나요? 전달했다면 '물건 전달 완료'를 눌러 주세요."))) {
                handoverCount++;
            }
        }

        // 2. 내일이 반납일인 거래 → 빌린 사람과 다음 예약자
        for (Trade trade : tradeRepository.findAllByTradeStatusAndTradeEndate(TradeStatus.IN_PROGRESS, today.plusDays(1))) {
            if (trade.getReturnReportedAt() != null) {
                continue;
            }
            if (runIsolated(trade, () -> {
                notify(trade, trade.getRentee(), NotificationType.RETURN_OVERDUE_RENTEE, "내일이 반납일이에요",
                        "내일이 " + trade.getItem().getTitle() + " 반납일이에요.");
                notifyNextReserver(trade, "앞선 대여 반납 안내",
                        status -> "앞서 빌린 분의 반납일이 내일이에요. 늦어지면 바로 알려 드릴게요.");
            })) {
                dueTomorrowCount++;
            }
        }

        log.info("저녁 알림 발송 완료 - 전달 확인 {}건, 반납 전날 {}건", handoverCount, dueTomorrowCount);
    }

    // LAZY 로딩 실패(지워진 물건 등) 같은 비-저장소 예외를 거래별로 격리한다.
    // DB·저장소 예외는 트랜잭션이 롤백 전용이 되어 여기서 잡아도 그날 알림이 트랜잭션째 실패한다
    private boolean runIsolated(Trade trade, Runnable notification) {
        try {
            notification.run();
            return true;
        } catch (Exception e) {
            log.error("거래 알림 실패 - tradeId={}", trade.getId(), e);
            return false;
        }
    }

    /**
     * 같은 물건을 다음에 빌릴 사람에게 알립니다. 다음 예약은 빌려드려요 글에만 있습니다.
     * 알림을 누르면 받는 사람의 거래가 열려야 해서 다음 거래의 ID 를 싣습니다.
     */
    private void notifyNextReserver(Trade trade, String title, Function<TradeStatus, String> contentByNextStatus) {
        if (trade.getItem().getPostType() != PostType.SUPPLY) {
            return;
        }
        tradeRepository.findFirstByItemAndTradeStatusInAndTradeStdateAfterOrderByTradeStdateAsc(
                        trade.getItem(), WAITING_STATUSES, trade.getTradeEndate())
                .ifPresent(next -> notify(next, next.getRentee(), NotificationType.TRADE_NEXT_RESERVATION, title,
                        contentByNextStatus.apply(next.getTradeStatus())));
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

    /**
     * 임대인(빌려준 사람)에게 반납 확인을 요청하는 알림을 발행합니다. (반납일 당일·기한 초과 문구 동일)
     */
    private void notifyRenter(Trade trade) {
        eventPublisher.publishEvent(new NotificationCreatedEvent(
                trade.getRenter().getId(),
                NotificationType.RETURN_OVERDUE_RENTER,
                "반납 확인 필요",
                trade.getItem().getTitle() + "을(를) 받았나요? 반납을 확인해 주세요.",
                trade.getId().toString(),
                trade.getItem().getId(),
                trade.getItem().getTitle()
        ));
    }

    /**
     * 임차인(빌린 사람)에게 반납일 당일임을 알리는 알림을 발행합니다.
     * 알림 타입은 기한 초과와 같은 RETURN_OVERDUE_RENTEE 를 쓴다 (앱이 아는 알림 종류를 늘리지 않기 위함).
     */
    private void notifyRenteeDueToday(Trade trade) {
        eventPublisher.publishEvent(new NotificationCreatedEvent(
                trade.getRentee().getId(),
                NotificationType.RETURN_OVERDUE_RENTEE,
                "오늘이 반납일이에요",
                trade.getItem().getTitle() + " 반납하는 날이에요. 물건을 반납해 주세요.",
                trade.getId().toString(),
                trade.getItem().getId(),
                trade.getItem().getTitle()
        ));
    }

    /**
     * 임차인(빌린 사람)에게 반납 기한이 지났으니 반납을 독촉하는 알림을 발행합니다.
     */
    private void notifyRenteeOverdue(Trade trade) {
        eventPublisher.publishEvent(new NotificationCreatedEvent(
                trade.getRentee().getId(),
                NotificationType.RETURN_OVERDUE_RENTEE,
                "반납 기한 초과",
                trade.getItem().getTitle() + " 반납 기간이 지났어요. 반납해 주세요.",
                trade.getId().toString(),
                trade.getItem().getId(),
                trade.getItem().getTitle()
        ));
    }
}

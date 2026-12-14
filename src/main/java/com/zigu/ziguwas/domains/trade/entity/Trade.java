package com.zigu.ziguwas.domains.trade.entity;

import java.time.LocalDateTime;
import org.springframework.data.jpa.domain.support.AuditingEntityListener;
import org.springframework.data.annotation.LastModifiedDate;
import org.springframework.data.annotation.CreatedDate;
import jakarta.persistence.Table;
import jakarta.persistence.Index;
import jakarta.persistence.EntityListeners;
import com.zigu.ziguwas.domains.item.entity.Item;
import com.zigu.ziguwas.domains.item.entity.ItemStatus;
import com.zigu.ziguwas.domains.item.entity.PostType;
import com.zigu.ziguwas.domains.user.entity.User;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.ColumnDefault;

import java.time.LocalDate;


@Entity
@Table(name = "trade", indexes = {@Index(name = "idx_trade_item", columnList = "item_id"), @Index(name = "idx_trade_renter", columnList = "renter_id"), @Index(name = "idx_trade_rentee", columnList = "rentee_id")})
@EntityListeners(AuditingEntityListener.class)
@NoArgsConstructor
@AllArgsConstructor
@Getter
@Builder
public class Trade {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "trade_id")
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "item_id", nullable = false)
    private Item item;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "renter_id", nullable = false)
    private User renter; // 임대인ID (빌려주는 자)

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "rentee_id", nullable = false)
    private User rentee; // 임차인ID

    // 거래를 만들 때의 하루 단가. 주인이 나중에 가격을 고치거나 물건을 지워도 이 거래의 금액은 바뀌지 않게 따로 남긴다.
    @Column(name = "day_per_price", nullable = false)
    private Long dayPerPrice;

    @Column(name = "period", nullable = false)
    private Long period; // 대여기간, 시작일부터 종료일까지의 기간을 포함.

    @Enumerated(EnumType.STRING)
    @Column(name = "trade_status", nullable = false)
    private TradeStatus tradeStatus;

    @Column(name = "trade_stdate", nullable = false)
    private LocalDate tradeStdate; // 대여 시작일

    @Column(name = "trade_endate", nullable = false)
    private LocalDate tradeEndate; // 대여 종료일

    @Column(name = "trade_reqdate", nullable = false)
    private LocalDate tradeReqdate; // 대여 요청일 (거래요청시 Trade Entity 생성되니까 거래요청은 NOT NULL)

    @Column(name = "trade_resdate")
    private LocalDate tradeResdate; // 대여 수락일

    // 요청글에 공급자(임대인)가 먼저 제안한 거래인지 여부. 마이페이지 보낸/받은 요청 방향 구분에 사용한다.
    // 기존 거래는 모두 임차인이 먼저 요청한 거래이므로 DB 기본값을 false로 지정한다.
    @Builder.Default
    @ColumnDefault("false")
    @Column(name = "proposed_by_renter", nullable = false)
    private boolean proposedByRenter = false;

    // 거래가 만들어진 시각 (요청일은 날짜만 남아 있어서 시각까지 따로 기록)
    @CreatedDate
    @Column(name = "created_at", updatable = false, nullable = false)
    private LocalDateTime createdAt;

    // 마지막으로 바뀐 시각
    @LastModifiedDate
    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    // 반납 처리된 시각 (연체 판단·거래 기록 보존용). 반납 전에는 null
    @Column(name = "returned_at")
    private LocalDateTime returnedAt;

    // 약속 시각·장소. 시각은 다른 시각 칸처럼 UTC 로 저장하고, 장소는 수락할 때 글의 희망 장소로 미리 채운다
    @Column(name = "appointment_at")
    private LocalDateTime appointmentAt;

    @Column(name = "appointment_place", length = 100)
    private String appointmentPlace;

    // 빌려주는 사람이 '물건 전달 완료'를 누른 시각
    @Column(name = "handed_over_at")
    private LocalDateTime handedOverAt;

    // 빌린 사람이 '반납했어요'를 누른 시각. 값이 있으면 연체 계산을 멈춘다
    @Column(name = "return_reported_at")
    private LocalDateTime returnReportedAt;

    @Column(name = "canceled_at")
    private LocalDateTime canceledAt;

    // 탈퇴한 사용자도 남겨야 해서 연관관계 없이 ID 값만 저장한다
    @Column(name = "canceled_by_user_id")
    private Long canceledByUserId;

    // TradeCancelReason 코드. enum 칸으로 두면 DB CHECK 제약이 생겨 사유를 바꿀 때마다 SQL 이 필요해 문자열로 둔다
    @Column(name = "cancel_reason", length = 30)
    private String cancelReason;

    @Column(name = "cancel_reason_detail", length = 100)
    private String cancelReasonDetail;

    /** 글쓴이(수락·거절·약속 확정하는 사람). 요청글 거래는 빌리는 사람이 글쓴이다. */
    public User getAuthor() {
        return proposedByRenter ? rentee : renter;
    }

    /** 신청(제안)한 사람 */
    public User getApplicant() {
        return proposedByRenter ? renter : rentee;
    }

    /**
     * 연체 여부. 반납일 당일은 연체가 아니고, '반납했어요'를 누르면 계산을 멈춘다.
     *
     * @param todayKst 한국 시간 기준 오늘
     */
    public boolean isOverdue(LocalDate todayKst) {
        return tradeStatus == TradeStatus.IN_PROGRESS
                && returnReportedAt == null
                && todayKst.isAfter(tradeEndate);
    }

    /**
     * 약속을 확정하거나 바꿉니다. 장소를 비워 보내면 기존 값을 유지합니다.
     */
    public void schedule(LocalDateTime appointmentAtUtc, String place) {
        this.tradeStatus = TradeStatus.SCHEDULED;
        this.appointmentAt = appointmentAtUtc;
        updateAppointmentPlace(place);
    }

    public void updateAppointmentPlace(String place) {
        if (place != null && !place.isBlank()) {
            this.appointmentPlace = place;
        }
    }

    /** 물건 전달 완료. 이때부터 대여 중이다. */
    public void handOver() {
        updateStatus(TradeStatus.IN_PROGRESS);
        this.handedOverAt = LocalDateTime.now();
    }

    public void reportReturn() {
        this.returnReportedAt = LocalDateTime.now();
    }

    /** 빌려준 사람이 아직 못 받았다고 하면 신고를 지워 연체 계산을 다시 시작한다. */
    public void disputeReturn() {
        this.returnReportedAt = null;
    }

    /**
     * 신청 철회(사유 없음) 또는 사유 취소.
     */
    public void cancel(Long userId, String reason, String reasonDetail) {
        this.tradeStatus = TradeStatus.CANCELED;
        this.canceledAt = LocalDateTime.now();
        this.canceledByUserId = userId;
        this.cancelReason = reason;
        this.cancelReasonDetail = reasonDetail;
    }

    /**
     * 거래 상태를 변경하고 아이템의 상태도 함께 제어합니다.
     * @param newTradeStatus 변경할 거래 상태
     */
    public void updateStatus(TradeStatus newTradeStatus) {
        this.tradeStatus = newTradeStatus;
        if (newTradeStatus == TradeStatus.RETURNED) {
            this.returnedAt = LocalDateTime.now();
        }

        if (newTradeStatus == TradeStatus.IN_PROGRESS) {
            this.item.updateItemStatus(ItemStatus.RENTING);
        } else if (newTradeStatus == TradeStatus.RETURNED && this.item.getPostType() != PostType.DEMAND) {
            // 요청글은 한 번 매칭되면 반납 후에도 "매칭완료"로 남겨 다른 제안이 다시 수락되지 않게 한다.
            this.item.updateItemStatus(ItemStatus.REGISTERED);
        }
    }

    /**
     * 총 대여 금액을 계산합니다.
     *
     * @return (거래 당시 하루 가격 * 대여 일수)
     */
    public Long calculateTotalPrice() {
        if (this.dayPerPrice == null || this.period == null) {
            return 0L; // 혹시나 하는 null일때..
        }
        return this.dayPerPrice * this.period;
    }

    /**
     * 대여 종료일을 계산합니다.
     * period는 시작일과 종료일을 모두 포함한 일수이므로 (period - 1)을 더한다.
     */
    public LocalDate getEndDate() {
        if (tradeStdate == null || period == null){
            return null;
        }
        return tradeStdate.plusDays(period - 1);
    }

    /**
     * 대여 승인일을 기록합니다.
     * 대여 시작/종료일은 신청 시점에 이미 확정되어 있으므로(캘린더 기반 예약)
     * 승인 시점에 덮어쓰지 않습니다.
     */
    public void markAccepted(LocalDate resDate) {
        this.tradeResdate = resDate;
    }
}

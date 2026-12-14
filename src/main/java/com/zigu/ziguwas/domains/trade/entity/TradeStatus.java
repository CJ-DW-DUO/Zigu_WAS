package com.zigu.ziguwas.domains.trade.entity;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

import java.util.List;

@Getter
@RequiredArgsConstructor
public enum TradeStatus {

    // 대여 상태
    ACCEPTED("수락됨"),          // 수락됨, 약속 시각 미확정
    SCHEDULED("약속 확정"),
    IN_PROGRESS("대여 중"),      // 물건을 넘긴 뒤부터
    RETURNED("반납 완료"),
    CANCELED("취소됨"),
    NOT_PROCEEDED("거래 미진행"), // 전달 없이 반납일이 지남

    // 대여 요청 상태
    REQUESTED("신청됨"),
    REJECTED("거절됨");

    // 상태 목록을 여러 곳에 직접 적으면 새 상태를 넣을 때 빠뜨리기 쉬워 여기에 모은다
    public static final List<TradeStatus> ACTIVE = List.of(REQUESTED, ACCEPTED, SCHEDULED, IN_PROGRESS); // 끝나지 않은 거래
    public static final List<TradeStatus> AGREED = List.of(ACCEPTED, SCHEDULED, IN_PROGRESS);            // 수락 이후
    public static final List<TradeStatus> BEFORE_HANDOVER = List.of(ACCEPTED, SCHEDULED);                // 수락 후 전달 전

    private final String description;
}

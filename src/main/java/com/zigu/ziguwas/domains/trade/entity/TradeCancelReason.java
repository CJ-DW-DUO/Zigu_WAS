package com.zigu.ziguwas.domains.trade.entity;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

import java.util.Arrays;

/**
 * 거래 취소 사유. 코드(name)를 DB 에 문자열로 저장하므로 목록은 여기만 고치면 된다.
 */
@Getter
@RequiredArgsConstructor
public enum TradeCancelReason {

    SCHEDULE_CHANGED("일정이 바뀌었어요", false),
    NO_CONTACT("상대와 연락이 안 돼요", false),
    ITEM_CONDITION_MISMATCH("물건 상태가 설명과 달라요", false),
    PREVIOUS_RENTAL_OVERDUE("이전 대여가 연체 중이에요", false),
    FOUND_ANOTHER("다른 방법을 찾았어요", false),
    OTHER("기타(직접 입력)", true);

    private final String label;
    private final boolean needsDetail;

    /** 저장된 코드의 화면 이름. 목록에서 뺀 옛 코드는 코드 그대로, 사유가 없으면 null. */
    public static String labelOf(String code) {
        return Arrays.stream(values())
                .filter(reason -> reason.name().equals(code))
                .map(TradeCancelReason::getLabel)
                .findFirst()
                .orElse(code);
    }
}

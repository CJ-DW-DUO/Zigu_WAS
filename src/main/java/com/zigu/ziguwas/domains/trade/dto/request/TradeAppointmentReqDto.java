package com.zigu.ziguwas.domains.trade.dto.request;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.OffsetDateTime;

// 값 검증은 서비스에서 한다 (잘못된 약속은 INVALID_APPOINTMENT 한 가지 코드로 응답)
@Data
@Schema(description = "약속 확정·수정 요청 정보")
public class TradeAppointmentReqDto {

    @Schema(description = "약속 시각. +09:00 같은 시간대 표기를 꼭 붙인다", example = "2026-03-10T15:00:00+09:00")
    private OffsetDateTime appointmentAt;

    @Schema(description = "약속 장소 (100자 이하). 생략하거나 비우면 기존 값 유지", example = "학생회관 앞")
    private String appointmentPlace;
}

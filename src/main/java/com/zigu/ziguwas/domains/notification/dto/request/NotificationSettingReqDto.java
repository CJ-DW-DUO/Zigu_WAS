package com.zigu.ziguwas.domains.notification.dto.request;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Getter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class NotificationSettingReqDto {

    // 보내지 않은 항목(null)은 바꾸지 않는다 — boolean 이면 빠진 항목이 false 로 꺼진다
    @Schema(description = "채팅 알림 수신 여부 (생략하면 그대로)", example = "true")
    private Boolean chatNotiEnabled;

    @Schema(description = "거래 알림 수신 여부 (생략하면 그대로)", example = "true")
    private Boolean tradeNotiEnabled;

    @Schema(description = "마케팅 알림 수신 여부 (생략하면 그대로)", example = "false")
    private Boolean marketingNotiEnabled;
}

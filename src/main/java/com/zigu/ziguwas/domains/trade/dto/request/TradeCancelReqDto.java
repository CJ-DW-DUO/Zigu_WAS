package com.zigu.ziguwas.domains.trade.dto.request;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

// 값 검증은 서비스에서 한다 (잘못된 사유는 INVALID_CANCEL_REASON 한 가지 코드로 응답)
@Data
@Schema(description = "거래 취소 요청 정보")
public class TradeCancelReqDto {

    @Schema(description = "취소 사유 코드 (GET /api/v1/trades/cancel-reasons)", example = "ITEM_CONDITION_MISMATCH")
    private String reason;

    @Schema(description = "직접 입력 내용. needsDetail 인 사유(OTHER)일 때 1~100자 필수", example = "")
    private String reasonDetail;
}

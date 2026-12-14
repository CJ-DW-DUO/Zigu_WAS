package com.zigu.ziguwas.domains.trade.dto.response;

import com.zigu.ziguwas.domains.trade.entity.TradeCancelReason;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Builder;
import lombok.Getter;

@Getter
@Builder
@Schema(description = "거래 취소 사유")
public class TradeCancelReasonResDto {

    @Schema(description = "취소 요청에 보낼 코드", example = "SCHEDULE_CHANGED")
    private String code;

    @Schema(description = "화면에 보여 줄 이름", example = "일정이 바뀌었어요")
    private String label;

    @Schema(description = "직접 입력(reasonDetail)이 필요한지", example = "false")
    private boolean needsDetail;

    public static TradeCancelReasonResDto from(TradeCancelReason reason) {
        return TradeCancelReasonResDto.builder()
                .code(reason.name())
                .label(reason.getLabel())
                .needsDetail(reason.isNeedsDetail())
                .build();
    }
}

package com.zigu.ziguwas.domains.trade.dto.request;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JsonDeserializer;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.io.IOException;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;

// 값 검증은 서비스에서 한다 (잘못된 약속은 INVALID_APPOINTMENT 한 가지 코드로 응답)
@Data
@Schema(description = "약속 확정·수정 요청 정보")
public class TradeAppointmentReqDto {

    @Schema(description = "약속 시각. +09:00 같은 시간대 표기를 꼭 붙인다", example = "2026-03-10T15:00:00+09:00")
    @JsonDeserialize(using = OffsetDateTimeOrNull.class)
    private OffsetDateTime appointmentAt;

    @Schema(description = "약속 장소 (100자 이하). 생략하거나 비우면 기존 값 유지", example = "학생회관 앞")
    private String appointmentPlace;

    // 시간대가 없거나 형식이 틀리면 비워 두어, 코드 없는 파싱 오류 대신 INVALID_APPOINTMENT 가 나가게 한다
    static class OffsetDateTimeOrNull extends JsonDeserializer<OffsetDateTime> {
        @Override
        public OffsetDateTime deserialize(JsonParser parser, DeserializationContext context) throws IOException {
            try {
                return OffsetDateTime.parse(parser.readValueAs(String.class));
            } catch (DateTimeParseException e) {
                return null;
            }
        }
    }
}

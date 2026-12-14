package com.zigu.ziguwas.domains.trade.api;

import com.zigu.ziguwas.domains.trade.dto.request.TradeAppointmentReqDto;
import com.zigu.ziguwas.domains.trade.dto.request.TradeCancelReqDto;
import com.zigu.ziguwas.domains.trade.dto.request.TradeOfferReqDto;
import com.zigu.ziguwas.domains.trade.dto.request.TradeProposeReqDto;
import com.zigu.ziguwas.domains.trade.dto.response.TradeCancelReasonResDto;
import com.zigu.ziguwas.security.CustomUserDetails;
import jakarta.validation.Valid;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;

import java.util.List;

@Tag(name = "Trade API", description = "거래(대여) 관련 API 입니다.")
public interface TradeApi {

    @Operation(summary = "거래 제안", description = "임차인이 특정 매물에 대해 대여 거래를 제안합니다.")
    @ApiResponses({
            @ApiResponse(responseCode = "201", description = "거래 제안 성공"),
            @ApiResponse(responseCode = "400", description = "요청 값 오류 (날짜 누락은 {필드: 메시지} 형태로 응답)",
                    content = @Content(mediaType = "application/json", examples = {
                            @ExampleObject(name = "날짜 누락", value = "{\"startDate\": \"대여시작 날짜는 비울 수 없습니다.\", \"endDate\": \"대여종료 날짜는 비울 수 없습니다.\"}"),
                            @ExampleObject(name = "종료일이 시작일보다 빠름", value = "{\"status\": 400, \"message\": \"종료일은 시작일보다 빠를 수 없습니다.\"}"),
                            @ExampleObject(name = "지난 날짜", value = "{\"status\": 400, \"message\": \"지난 날짜로는 대여를 신청할 수 없습니다.\"}"),
                            @ExampleObject(name = "중복 신청", value = "{\"status\": 400, \"message\": \"진행중인 거래가 있습니다.\"}")
                    })),
            @ApiResponse(responseCode = "403", description = "다른 대학교 매물이거나 차단 관계",
                    content = @Content(mediaType = "application/json", examples = {
                            @ExampleObject(name = "대학 불일치", value = "{\"status\": 403, \"message\": \"해당 대학에 대한 권한이 없습니다.\"}"),
                            @ExampleObject(name = "차단 관계", value = "{\"status\": 403, \"message\": \"차단 관계인 사용자와는 거래할 수 없습니다.\"}")
                    })),
            @ApiResponse(responseCode = "404", description = "사용자 또는 아이템을 찾을 수 없음",
                    content = @Content(mediaType = "application/json", examples = {
                            @ExampleObject(name = "사용자 없음", value = "{\"status\": 404, \"message\": \"사용자를 찾을 수 없습니다.\"}"),
                            @ExampleObject(name = "아이템 없음", value = "{\"status\": 404, \"message\": \"아이템을 찾을 수 없습니다.\"}")
                    })),
            @ApiResponse(responseCode = "409", description = "같은 기간에 이미 신청·대여가 있거나 등록자가 막아 둔 기간 (신청만 있어도 잠김)",
                    content = @Content(mediaType = "application/json", examples = {
                            @ExampleObject(value = "{\"status\": 409, \"message\": \"선택한 기간은 이미 대여 중입니다.\", \"code\": \"TRADE_PERIOD_CONFLICT\"}")
                    }))
    })
    ResponseEntity<?> tradeOffer(
            @Parameter(hidden = true) @AuthenticationPrincipal CustomUserDetails details,
            @Parameter(description = "대여 제안 요청 정보") @RequestBody @Valid TradeOfferReqDto dto
    );

    @Operation(summary = "요청글 대여 제안",
            description = "공급자가 요청글(DEMAND)에 물건을 빌려주겠다고 제안합니다. 대여 기간과 희망가는 요청글에 적힌 값으로 확정되며, 요청글 작성자가 수락/거절합니다.")
    @ApiResponses({
            @ApiResponse(responseCode = "201", description = "제안 성공"),
            @ApiResponse(responseCode = "400", description = "제안 불가 상태",
                    content = @Content(mediaType = "application/json", examples = {
                            @ExampleObject(name = "요청글이 아님", value = "{\"status\": 400, \"message\": \"해당 게시글 유형에서는 처리할 수 없는 요청입니다.\"}"),
                            @ExampleObject(name = "본인 요청글", value = "{\"status\": 400, \"message\": \"자신의 요청글에는 제안할 수 없습니다.\"}"),
                            @ExampleObject(name = "이미 매칭됨", value = "{\"status\": 400, \"message\": \"이미 해당 매물은 대여중입니다.\"}"),
                            @ExampleObject(name = "중복 제안", value = "{\"status\": 400, \"message\": \"진행중인 거래가 있습니다.\"}"),
                            @ExampleObject(name = "희망 기간 오류", value = "{\"status\": 400, \"message\": \"희망 대여 기간이 올바르지 않습니다.\"}"),
                            @ExampleObject(name = "희망 시작일이 지남", value = "{\"status\": 400, \"message\": \"지난 날짜로는 대여를 신청할 수 없습니다.\", \"code\": \"TRADE_PAST_DATE\"}")
                    })),
            @ApiResponse(responseCode = "403", description = "다른 대학교 요청글이거나 차단 관계",
                    content = @Content(mediaType = "application/json", examples = {
                            @ExampleObject(name = "대학 불일치", value = "{\"status\": 403, \"message\": \"해당 대학에 대한 권한이 없습니다.\"}"),
                            @ExampleObject(name = "차단 관계", value = "{\"status\": 403, \"message\": \"차단된 사용자와는 채팅할 수 없습니다.\"}")
                    })),
            @ApiResponse(responseCode = "404", description = "사용자 또는 아이템을 찾을 수 없음")
    })
    ResponseEntity<?> proposeToDemand(
            @Parameter(hidden = true) @AuthenticationPrincipal CustomUserDetails details,
            @Parameter(description = "요청글 대여 제안 정보") @RequestBody @Valid TradeProposeReqDto dto
    );

    @Operation(summary = "대여 제안 수락", description = "들어온 대여 제안을 수락합니다. 공급글은 임대인이, 요청글은 요청글 작성자(임차인)가 수락합니다. "
            + "수락하면 '수락됨'이 되며, 물건 전달 완료를 누르기 전까지는 '대여 중'이 아닙니다. 시작일이 지난 신청은 400(TRADE_REQUEST_EXPIRED).")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "제안 수락 성공"),
            @ApiResponse(responseCode = "400", description = "수락할 사람이 아니거나, 거래 상태가 요청중이 아니거나, 시작일이 지났거나, 매물이 이미 매칭됨",
                    content = @Content(mediaType = "application/json", examples = {
                            @ExampleObject(name = "임대인 불일치", value = "{\"status\": 400, \"message\": \"로그인정보와 임대인정보가 일치하지 않습니다.\", \"code\": \"RENTER_NOT_MATCHED\"}"),
                            @ExampleObject(name = "요청글 작성자 불일치", value = "{\"status\": 400, \"message\": \"로그인정보와 요청글 작성자 정보가 일치하지 않습니다.\", \"code\": \"REQUESTER_NOT_MATCHED\"}"),
                            @ExampleObject(name = "거래 상태 오류", value = "{\"status\": 400, \"message\": \"거래가 요청상태가 아닙니다.\", \"code\": \"TRADE_STATUS_NOT_REQUESTED\"}"),
                            @ExampleObject(name = "시작일이 지남", value = "{\"status\": 400, \"message\": \"시작일이 지난 신청은 수락할 수 없습니다.\", \"code\": \"TRADE_REQUEST_EXPIRED\"}"),
                            @ExampleObject(name = "매물 대여중", value = "{\"status\": 400, \"message\": \"이미 해당 매물은 대여중입니다.\", \"code\": \"ITEM_ALREADY_RENTING\"}")
                    })),
            @ApiResponse(responseCode = "404", description = "거래가 없거나 거래 당사자가 아님, 또는 삭제된 매물",
                    content = @Content(mediaType = "application/json", examples = {
                            @ExampleObject(name = "거래 없음", value = "{\"status\": 404, \"message\": \"해당 거래내역을 찾을 수 없습니다.\", \"code\": \"TRADE_NOT_FOUND\"}"),
                            @ExampleObject(name = "삭제된 매물", value = "{\"status\": 404, \"message\": \"이미 삭제된 item입니다.\", \"code\": \"DELETED_ITEM\"}")
                    })),
            @ApiResponse(responseCode = "409", description = "그 사이 같은 기간의 다른 거래가 수락됐거나 등록자가 막아 둔 기간",
                    content = @Content(mediaType = "application/json", examples = {
                            @ExampleObject(value = "{\"status\": 409, \"message\": \"선택한 기간은 이미 대여 중입니다.\", \"code\": \"TRADE_PERIOD_CONFLICT\"}")
                    }))
    })
    ResponseEntity<?> approveTrade(
            @Parameter(hidden = true) @AuthenticationPrincipal CustomUserDetails details,
            @Parameter(description = "수락할 거래 ID") @PathVariable Long tradeId
    );

    @Operation(summary = "대여 제안 거절", description = "들어온 대여 제안을 거절합니다. 공급글은 임대인이, 요청글은 요청글 작성자(임차인)가 거절합니다.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "제안 거절 성공"),
            @ApiResponse(responseCode = "400", description = "거절할 사람이 아니거나 거래 상태가 요청중이 아님",
                    content = @Content(mediaType = "application/json", examples = {
                            @ExampleObject(name = "임대인 불일치", value = "{\"status\": 400, \"message\": \"로그인정보와 임대인정보가 일치하지 않습니다.\", \"code\": \"RENTER_NOT_MATCHED\"}"),
                            @ExampleObject(name = "요청글 작성자 불일치", value = "{\"status\": 400, \"message\": \"로그인정보와 요청글 작성자 정보가 일치하지 않습니다.\", \"code\": \"REQUESTER_NOT_MATCHED\"}"),
                            @ExampleObject(name = "거래 상태 오류", value = "{\"status\": 400, \"message\": \"거래가 요청상태가 아닙니다.\", \"code\": \"TRADE_STATUS_NOT_REQUESTED\"}")
                    })),
            @ApiResponse(responseCode = "404", description = "거래가 없거나 거래 당사자가 아님, 또는 삭제된 매물",
                    content = @Content(mediaType = "application/json", examples = {
                            @ExampleObject(value = "{\"status\": 404, \"message\": \"해당 거래내역을 찾을 수 없습니다.\", \"code\": \"TRADE_NOT_FOUND\"}")
                    }))
    })
    ResponseEntity<?> rejectTrade(
            @Parameter(hidden = true) @AuthenticationPrincipal CustomUserDetails details,
            @Parameter(description = "거절할 거래 ID") @PathVariable Long tradeId
    );

    @Operation(summary = "대여 반납 확인", description = "임대인이 물건을 반납받았음을 확인하여 거래를 종료합니다.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "반납 확인 성공"),
            @ApiResponse(responseCode = "400", description = "빌려주는 사람이 아니거나 대여 중이 아님",
                    content = @Content(mediaType = "application/json", examples = {
                            @ExampleObject(name = "임대인 불일치", value = "{\"status\": 400, \"message\": \"로그인정보와 임대인정보가 일치하지 않습니다.\", \"code\": \"RENTER_NOT_MATCHED\"}"),
                            @ExampleObject(name = "거래 상태 오류", value = "{\"status\": 400, \"message\": \"거래가 요청상태가 아닙니다.\", \"code\": \"TRADE_STATUS_NOT_REQUESTED\"}")
                    })),
            @ApiResponse(responseCode = "404", description = "거래가 없거나 거래 당사자가 아님, 또는 삭제된 매물",
                    content = @Content(mediaType = "application/json", examples = {
                            @ExampleObject(value = "{\"status\": 404, \"message\": \"해당 거래내역을 찾을 수 없습니다.\", \"code\": \"TRADE_NOT_FOUND\"}")
                    }))
    })
    ResponseEntity<?> returnTradeCheck(
            @Parameter(hidden = true) @AuthenticationPrincipal CustomUserDetails details,
            @Parameter(description = "반납 확인할 거래 ID") @PathVariable Long tradeId
    );

    @Operation(summary = "신청 철회", description = "수락 전(신청됨)에 신청(제안)한 사람이 거둬들입니다. 거래는 '취소됨'이 됩니다.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "철회 성공"),
            @ApiResponse(responseCode = "400", description = "신청됨 상태가 아님",
                    content = @Content(mediaType = "application/json", examples = {
                            @ExampleObject(value = "{\"status\": 400, \"message\": \"지금 거래 상태에서는 할 수 없는 동작입니다.\", \"code\": \"TRADE_STATUS_NOT_ALLOWED\"}")
                    })),
            @ApiResponse(responseCode = "403", description = "신청한 사람이 아님",
                    content = @Content(mediaType = "application/json", examples = {
                            @ExampleObject(value = "{\"status\": 403, \"message\": \"이 거래에서 할 수 없는 동작입니다.\", \"code\": \"TRADE_ROLE_NOT_ALLOWED\"}")
                    })),
            @ApiResponse(responseCode = "404", description = "거래가 없거나 거래 당사자가 아님")
    })
    ResponseEntity<?> withdraw(
            @Parameter(hidden = true) @AuthenticationPrincipal CustomUserDetails details,
            @Parameter(description = "거래 ID") @PathVariable Long tradeId
    );

    @Operation(summary = "약속 확정·수정",
            description = "글쓴이가 수락됨·약속 확정 상태에서 약속 시각과 장소를 정합니다. 시각은 시간대(+09:00)를 붙여 보내고, "
                    + "지금 이후이면서 한국 날짜로 반납일을 넘길 수 없습니다. 반납일이 지난 거래는 약속을 정할 수 없습니다"
                    + "(TRADE_STATUS_NOT_ALLOWED). 서버는 UTC 로 저장합니다.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "약속 저장 성공"),
            @ApiResponse(responseCode = "400", description = "약속 값(시간대 표기 없음 포함) 또는 거래 상태 오류",
                    content = @Content(mediaType = "application/json", examples = {
                            @ExampleObject(name = "약속 값 오류", value = "{\"status\": 400, \"message\": \"약속 정보가 올바르지 않습니다. 시각은 지금 이후부터 반납일까지, 장소는 100자 이내로 입력해 주세요.\", \"code\": \"INVALID_APPOINTMENT\"}"),
                            @ExampleObject(name = "거래 상태 오류", value = "{\"status\": 400, \"message\": \"지금 거래 상태에서는 할 수 없는 동작입니다.\", \"code\": \"TRADE_STATUS_NOT_ALLOWED\"}")
                    })),
            @ApiResponse(responseCode = "403", description = "글쓴이가 아님"),
            @ApiResponse(responseCode = "404", description = "거래가 없거나 거래 당사자가 아님")
    })
    ResponseEntity<?> setAppointment(
            @Parameter(hidden = true) @AuthenticationPrincipal CustomUserDetails details,
            @Parameter(description = "거래 ID") @PathVariable Long tradeId,
            @RequestBody TradeAppointmentReqDto dto
    );

    @Operation(summary = "물건 전달 완료", description = "빌려주는 사람이 수락됨·약속 확정 상태에서 누르면 '대여 중'이 됩니다. 반납일이 지나면 누를 수 없습니다.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "전달 처리 성공"),
            @ApiResponse(responseCode = "400", description = "거래 상태 오류 (TRADE_STATUS_NOT_ALLOWED)"),
            @ApiResponse(responseCode = "403", description = "빌려주는 사람이 아님 (TRADE_ROLE_NOT_ALLOWED)"),
            @ApiResponse(responseCode = "404", description = "거래가 없거나 거래 당사자가 아님")
    })
    ResponseEntity<?> handOver(
            @Parameter(hidden = true) @AuthenticationPrincipal CustomUserDetails details,
            @Parameter(description = "거래 ID") @PathVariable Long tradeId
    );

    @Operation(summary = "거래 취소", description = "수락됨·약속 확정 상태에서 양쪽 모두 사유를 골라 취소합니다. 사유 목록은 GET /api/v1/trades/cancel-reasons.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "취소 성공"),
            @ApiResponse(responseCode = "400", description = "사유 또는 거래 상태 오류",
                    content = @Content(mediaType = "application/json", examples = {
                            @ExampleObject(name = "사유 오류", value = "{\"status\": 400, \"message\": \"취소 사유가 올바르지 않습니다.\", \"code\": \"INVALID_CANCEL_REASON\"}"),
                            @ExampleObject(name = "거래 상태 오류", value = "{\"status\": 400, \"message\": \"지금 거래 상태에서는 할 수 없는 동작입니다.\", \"code\": \"TRADE_STATUS_NOT_ALLOWED\"}")
                    })),
            @ApiResponse(responseCode = "404", description = "거래가 없거나 거래 당사자가 아님")
    })
    ResponseEntity<?> cancel(
            @Parameter(hidden = true) @AuthenticationPrincipal CustomUserDetails details,
            @Parameter(description = "거래 ID") @PathVariable Long tradeId,
            @RequestBody TradeCancelReqDto dto
    );

    @Operation(summary = "반납했어요",
            description = "빌린 사람이 대여 중에 누릅니다. 연체 계산이 멈추고 24시간 뒤 자동으로 반납 완료됩니다. 두 번 눌러도 200 이며 알림은 한 번만 갑니다.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "반납 신고 성공"),
            @ApiResponse(responseCode = "400", description = "대여 중이 아님 (TRADE_STATUS_NOT_ALLOWED)"),
            @ApiResponse(responseCode = "403", description = "빌린 사람이 아님 (TRADE_ROLE_NOT_ALLOWED)"),
            @ApiResponse(responseCode = "404", description = "거래가 없거나 거래 당사자가 아님")
    })
    ResponseEntity<?> reportReturn(
            @Parameter(hidden = true) @AuthenticationPrincipal CustomUserDetails details,
            @Parameter(description = "거래 ID") @PathVariable Long tradeId
    );

    @Operation(summary = "아직 못 받았어요", description = "빌려주는 사람이 반납 신고를 취소합니다. 다시 '대여 중'이 되고 연체 계산이 이어집니다.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "처리 성공"),
            @ApiResponse(responseCode = "400", description = "반납 신고가 없거나 대여 중이 아님 (TRADE_STATUS_NOT_ALLOWED)"),
            @ApiResponse(responseCode = "403", description = "빌려주는 사람이 아님 (TRADE_ROLE_NOT_ALLOWED)"),
            @ApiResponse(responseCode = "404", description = "거래가 없거나 거래 당사자가 아님")
    })
    ResponseEntity<?> disputeReturn(
            @Parameter(hidden = true) @AuthenticationPrincipal CustomUserDetails details,
            @Parameter(description = "거래 ID") @PathVariable Long tradeId
    );

    @Operation(summary = "취소 사유 목록", description = "거래 취소 화면에 보여 줄 사유 목록입니다. needsDetail 이 true 면 reasonDetail 을 입력받습니다.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "조회 성공")
    })
    ResponseEntity<List<TradeCancelReasonResDto>> getCancelReasons();
}

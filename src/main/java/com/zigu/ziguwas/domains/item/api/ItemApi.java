package com.zigu.ziguwas.domains.item.api;

import com.zigu.ziguwas.domains.item.dto.request.ItemDelReqDto;
import com.zigu.ziguwas.domains.item.dto.request.ItemRegisterReqDto;
import com.zigu.ziguwas.domains.item.dto.request.ItemUpdateReqDto;
import com.zigu.ziguwas.domains.item.dto.response.ItemResDto;
import com.zigu.ziguwas.domains.trade.dto.request.ItemBlockWeekdayReqDto;
import com.zigu.ziguwas.domains.trade.dto.request.ItemBlockedDateReqDto;
import com.zigu.ziguwas.domains.trade.dto.response.ItemBlockRangeResDto;
import com.zigu.ziguwas.domains.trade.dto.response.ItemBlockWeekdayListResDto;
import com.zigu.ziguwas.domains.trade.dto.response.ItemBlockedDateListResDto;
import com.zigu.ziguwas.security.CustomUserDetails;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.List;

@Tag(name = "Item API", description = "아이템 등록 및 이미지 업로드 API")
@RequestMapping(value = "/api/v1/items", produces = MediaType.APPLICATION_JSON_VALUE)
public interface ItemApi {

    @Operation(
            summary = "1단계: 아이템 기본 정보 등록",
            description = """
                    새로운 아이템의 텍스트 정보를 먼저 등록합니다.

                    거래 희망 시간/장소 (공급글/요청글 공통)
                    - 시간무관: timeFlexible=true, preferredHours=[] (timeFlexible 미입력 시에도 시간무관)
                    - 시간 선택: timeFlexible=false, preferredHours=[8, 9, 15] (0~23시 중 1개 이상, 중복 제거 후 오름차순 저장)
                    - tradeLocation: 최대 100자 텍스트, 미입력 시 null
                    """
    )
    @ApiResponses({
            @ApiResponse(responseCode = "201", description = "아이템 등록 성공",
                    content = @Content(schema = @Schema(implementation = ItemResDto.class))
            ),
            @ApiResponse(responseCode = "400", description = "잘못된 요청 또는 인증 실패",
                    content = @Content(examples = {
                            @ExampleObject(name = "인증 실패", value = """
                                { "status": 400, "message": "인증되지 않은 사용자 입니다." }
                                """),
                            @ExampleObject(name = "접근 권한 없음", value = """
                                { "status": 400, "message": "허용되지 않은 접근입니다." }
                                """),
                            @ExampleObject(name = "거래 희망 시간 오류", value = """
                                { "status": 400, "message": "거래 희망 시간을 1개 이상 선택해 주세요. (0~23시)" }
                                """)
                    })
            ),
            @ApiResponse(responseCode = "404", description = "유저 정보 없음",
                    content = @Content(examples = @ExampleObject("""
                            { "status": 404, "message": "유저를 찾을 수 없습니다." }
                            """))
            )
    })
    @PostMapping
    ResponseEntity<ItemResDto> registerItem(
            @RequestBody @Valid ItemRegisterReqDto itemRegisterReqDto,
            @Parameter(hidden = true) @AuthenticationPrincipal CustomUserDetails customUserDetails
    );

    @Operation(
            summary = "2단계: 아이템 다중 이미지 업로드",
            description = "등록된 아이템에 실제 이미지 파일들을 업로드합니다."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "이미지 업로드 성공",
                    content = @Content(schema = @Schema(implementation = ItemResDto.class))
            ),
            @ApiResponse(responseCode = "400", description = "업로드 실패 또는 권한 없음",
                    content = @Content(examples = {
                            @ExampleObject(name = "파일 업로드 실패", value = """
                                { "status": 400, "message": "파일업로드 실패" }
                                """),
                            @ExampleObject(name = "허용되지 않은 접근", value = """
                                { "status": 400, "message": "허용되지 않은 접근입니다." }
                                """)
                    })
            ),
            @ApiResponse(responseCode = "404", description = "아이템 없음",
                    content = @Content(examples = @ExampleObject("""
                            { "status": 404, "message": "아이템을 찾을 수 없습니다." }
                            """))
            )
    })
    @PostMapping(value = "/{itemId}/images", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    ResponseEntity<ItemResDto> uploadItemImages(
            @Parameter(description = "이미지를 추가할 아이템 ID", required = true)
            @PathVariable("itemId") Long itemId,

            @Parameter(
                    description = "업로드할 이미지 파일 리스트",
                    content = @Content(mediaType = MediaType.MULTIPART_FORM_DATA_VALUE,
                            array = @ArraySchema(schema = @Schema(type = "string", format = "binary")))
            )
            @RequestPart("images") List<MultipartFile> images,
            @Parameter(hidden = true) @AuthenticationPrincipal CustomUserDetails customUserDetails
    );

    @Operation(
            summary = "아이템 이미지 삭제",
            description = "아이템에 등록된 특정 이미지를 삭제합니다. 본인의 아이템인 경우에만 삭제가 가능합니다."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "204", description = "이미지 삭제 성공"),
            @ApiResponse(responseCode = "400", description = "잘못된 요청 또는 권한 없음",
                    content = @Content(examples = {
                            @ExampleObject(name = "허용되지 않은 접근", value = """
                                { "status": 400, "message": "허용되지 않은 접근입니다." }
                                """),
                            @ExampleObject(name = "아이템-이미지 불일치", value = """
                                { "status": 400, "message": "해당 item에 속하지않은 image 입니다." }
                                """)
                    })
            ),
            @ApiResponse(responseCode = "404", description = "데이터 없음",
                    content = @Content(examples = {
                            @ExampleObject(name = "아이템 없음", value = """
                                { "status": 404, "message": "아이템을 찾을 수 없습니다." }
                                """),
                            @ExampleObject(name = "이미지 없음", value = """
                                { "status": 404, "message": "이미지를 찾을 수 없습니다." }
                                """)
                    })
            )
    })
    @DeleteMapping("/{itemId}/images")
    ResponseEntity<String> deleteItemImages(
            @PathVariable("itemId") Long itemId,
            @RequestBody ItemDelReqDto delDto,
            @Parameter(hidden = true) @AuthenticationPrincipal CustomUserDetails customUserDetails
    );

    @Operation(
            summary = "아이템 수정",
            description = """
                    기존에 등록된 아이템의 정보를 수정합니다. (전체 교체 방식)

                    거래 희망 시간/장소(timeFlexible, preferredHours, tradeLocation)도 요청 값으로 통째로 교체되므로,
                    수정 화면에서는 상세 조회로 받은 기존 값을 그대로 함께 보내야 합니다. (생략 시 시간무관, 장소 없음으로 저장)
                    """
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "수정 성공",
                    content = @Content(schema = @Schema(implementation = ItemResDto.class))
            ),
            @ApiResponse(responseCode = "400", description = "잘못된 요청 파라미터",
                    content = @Content(examples = @ExampleObject(name = "거래 희망 시간 오류", value = """
                            { "status": 400, "message": "거래 희망 시간을 1개 이상 선택해 주세요. (0~23시)" }
                            """))
            ),
            @ApiResponse(responseCode = "404", description = "아이템을 찾을 수 없음")
    })
    @PutMapping("/{itemId}")
    ResponseEntity<ItemResDto> updateItem(
            @PathVariable("itemId") Long itemId,
            @RequestBody @Valid ItemUpdateReqDto itemUpdateReqDto,
            @Parameter(hidden = true) @AuthenticationPrincipal CustomUserDetails customUserDetails
    );

    @Operation(
            summary = "아이템 게시글 삭제",
            description = "아이템 게시글과 관련된 모든 정보를 삭제합니다. 본인의 게시글만 삭제할 수 있습니다."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "삭제 완료",
                    content = @Content(examples = @ExampleObject(value = "삭제 완료."))
            ),
            @ApiResponse(responseCode = "400", description = "권한 없음",
                    content = @Content(examples = @ExampleObject(
                            name = "허용되지 않은 접근",
                            value = """
                                { "status": 400, "message": "허용되지 않은 접근입니다." }
                                """))
            ),
            @ApiResponse(responseCode = "404", description = "아이템 없음",
                    content = @Content(examples = @ExampleObject(
                            name = "아이템을 찾을 수 없음",
                            value = """
                                { "status": 404, "message": "아이템을 찾을 수 없습니다." }
                                """))
            )
    })
    @DeleteMapping("/{itemId}")
    ResponseEntity<String> deleteItem(
            @Parameter(description = "삭제할 아이템 ID", required = true)
            @PathVariable("itemId") Long itemId,

            @Parameter(hidden = true) @AuthenticationPrincipal CustomUserDetails customUserDetails
    );

    @Operation(
            summary = "아이템 상세 조회",
            description = "아이템의 상세 정보를 조회하며, 호출 시 조회수가 1 증가합니다. "
                    + "거래 희망 시간/장소(timeFlexible, preferredHours, tradeLocation)를 함께 반환하므로 수정 화면의 기존 선택값으로 사용합니다."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "조회 성공",
                    content = @Content(schema = @Schema(implementation = ItemResDto.class))
            ),
            @ApiResponse(responseCode = "401", description = "인증 실패 (토큰 없음 또는 만료)",
                    content = @Content(examples = @ExampleObject(value = """
                        { "status": 401, "message": "로그인이 필요합니다." }
                        """))
            ),
            @ApiResponse(responseCode = "404", description = "아이템 없음",
                    content = @Content(examples = @ExampleObject(value = """
                        { "status": 404, "message": "아이템을 찾을 수 없습니다." }
                        """))
            ),
            @ApiResponse(responseCode = "404", description = "탈퇴한 작성자의 아이템, 상세조회 불가",
                    content = @Content(examples = @ExampleObject(value = """
                        { "status": 404, "message": "탈퇴한 작성자의 매물 게시글은 상세 정보를 확인할 수 없습니다." }
                        """))
            ),
            @ApiResponse(responseCode = "403", description = "다른 대학교 아이템 접근 시도",
                    content = @Content(examples = @ExampleObject(value = """
                        { "status": 403, "message": "해당 대학에 대한 권한이 없습니다." }
                        """))
            )
    })
    @GetMapping("/{itemId}")
    ResponseEntity<ItemResDto> getItemDetail(
            @Parameter(description = "조회할 아이템 ID", required = true, example = "1")
            @PathVariable("itemId") Long itemId,

            @Parameter(hidden = true) @AuthenticationPrincipal CustomUserDetails customUserDetails
    );

    @Operation(
            summary = "아이템 대여 불가 기간 조회",
            description = "승인/진행 중인 거래(RESERVATION)와 등록자가 직접 설정한 차단(OWNER, 특정 날짜 + 매주 반복 요일)을 " +
                    "합쳐서 대여가 불가능한 기간 목록을 반환합니다. 예약 캘린더에서 차단된 날짜를 표시하는 데 사용합니다. " +
                    "반복 요일 차단은 [from, to] 구간 내의 실제 날짜로 펼쳐서 내려줍니다. " +
                    "from/to를 생략하면 오늘부터 90일간을 기본으로 조회합니다."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "조회 성공",
                    content = @Content(schema = @Schema(implementation = ItemBlockRangeResDto.class))
            ),
            @ApiResponse(responseCode = "400", description = "조회 기간이 잘못됨 (종료일이 시작일보다 빠름 / 기간이 366일 초과)",
                    content = @Content(examples = {
                            @ExampleObject(name = "종료일이 시작일보다 빠름", value = """
                                { "status": 400, "message": "종료일은 시작일보다 빠를 수 없습니다." }
                                """),
                            @ExampleObject(name = "기간이 366일 초과", value = """
                                { "status": 400, "message": "조회 기간은 최대 366일을 넘을 수 없습니다." }
                                """)
                    })
            ),
            @ApiResponse(responseCode = "403", description = "다른 대학 사용자의 조회",
                    content = @Content(examples = @ExampleObject(value = """
                        { "status": 403, "message": "해당 대학에 대한 권한이 없습니다.", "code": "DIFFERENT_UNIVERSITY_ACCESS" }
                        """))
            ),
            @ApiResponse(responseCode = "404", description = "아이템 없음",
                    content = @Content(examples = @ExampleObject(value = """
                        { "status": 404, "message": "아이템을 찾을 수 없습니다." }
                        """))
            )
    })
    @GetMapping("/{itemId}/block-ranges")
    ResponseEntity<ItemBlockRangeResDto> getItemBlockRanges(
            @Parameter(description = "조회할 아이템 ID", required = true, example = "1")
            @PathVariable("itemId") Long itemId,

            @Parameter(description = "조회 시작일 (생략 시 오늘)", example = "2026-09-01")
            @RequestParam(value = "from", required = false) LocalDate from,

            @Parameter(description = "조회 종료일 (생략 시 from + 90일)", example = "2026-12-01")
            @RequestParam(value = "to", required = false) LocalDate to,

            @Parameter(hidden = true) @AuthenticationPrincipal CustomUserDetails customUserDetails
    );

    @Operation(
            summary = "등록자 차단 날짜 목록 조회",
            description = "등록자 본인이 설정한 특정 날짜 차단 목록을 조회합니다. 등록/수정 화면에서 사용합니다."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "조회 성공",
                    content = @Content(schema = @Schema(implementation = ItemBlockedDateListResDto.class))
            ),
            @ApiResponse(responseCode = "403", description = "본인 소유 아이템이 아님",
                    content = @Content(examples = @ExampleObject(value = """
                        { "status": 403, "message": "권한이 없습니다." }
                        """))
            ),
            @ApiResponse(responseCode = "404", description = "아이템 없음",
                    content = @Content(examples = @ExampleObject(value = """
                        { "status": 404, "message": "아이템을 찾을 수 없습니다." }
                        """))
            )
    })
    @GetMapping("/{itemId}/blocks/dates")
    ResponseEntity<ItemBlockedDateListResDto> getBlockedDates(
            @Parameter(description = "조회할 아이템 ID", required = true, example = "1")
            @PathVariable("itemId") Long itemId,

            @Parameter(hidden = true) @AuthenticationPrincipal CustomUserDetails customUserDetails
    );

    @Operation(
            summary = "특정 날짜 대여 불가 차단",
            description = "등록자가 특정 날짜(들)를 대여 불가로 차단합니다. 이미 차단된 날짜는 건너뜁니다."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "201", description = "차단 등록 성공"),
            @ApiResponse(responseCode = "400", description = "지난 날짜를 차단하려는 경우",
                    content = @Content(examples = @ExampleObject(value = """
                        { "status": 400, "message": "지난 날짜는 차단할 수 없습니다." }
                        """))
            ),
            @ApiResponse(responseCode = "403", description = "본인 소유 아이템이 아님"),
            @ApiResponse(responseCode = "404", description = "아이템 없음")
    })
    @PostMapping("/{itemId}/blocks/dates")
    ResponseEntity<Void> addBlockedDates(
            @Parameter(description = "대상 아이템 ID", required = true, example = "1")
            @PathVariable("itemId") Long itemId,

            @RequestBody @Valid ItemBlockedDateReqDto dto,

            @Parameter(hidden = true) @AuthenticationPrincipal CustomUserDetails customUserDetails
    );

    @Operation(
            summary = "특정 날짜 차단 해제",
            description = "등록자가 차단해둔 특정 날짜(들)를 해제합니다."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "204", description = "차단 해제 성공"),
            @ApiResponse(responseCode = "403", description = "본인 소유 아이템이 아님"),
            @ApiResponse(responseCode = "404", description = "아이템 없음")
    })
    @DeleteMapping("/{itemId}/blocks/dates")
    ResponseEntity<Void> removeBlockedDates(
            @Parameter(description = "대상 아이템 ID", required = true, example = "1")
            @PathVariable("itemId") Long itemId,

            @RequestBody @Valid ItemBlockedDateReqDto dto,

            @Parameter(hidden = true) @AuthenticationPrincipal CustomUserDetails customUserDetails
    );

    @Operation(
            summary = "등록자 반복 차단 요일 목록 조회",
            description = "등록자 본인이 설정한, 매주 반복되는 차단 요일 목록을 조회합니다. 등록/수정 화면에서 사용합니다."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "조회 성공",
                    content = @Content(schema = @Schema(implementation = ItemBlockWeekdayListResDto.class))
            ),
            @ApiResponse(responseCode = "403", description = "본인 소유 아이템이 아님"),
            @ApiResponse(responseCode = "404", description = "아이템 없음")
    })
    @GetMapping("/{itemId}/blocks/weekdays")
    ResponseEntity<ItemBlockWeekdayListResDto> getBlockedWeekdays(
            @Parameter(description = "조회할 아이템 ID", required = true, example = "1")
            @PathVariable("itemId") Long itemId,

            @Parameter(hidden = true) @AuthenticationPrincipal CustomUserDetails customUserDetails
    );

    @Operation(
            summary = "매주 반복 요일 대여 불가 차단",
            description = "등록자가 매주 반복되는 특정 요일(들)을 대여 불가로 차단합니다. 이미 차단된 요일은 건너뜁니다."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "201", description = "차단 등록 성공"),
            @ApiResponse(responseCode = "403", description = "본인 소유 아이템이 아님"),
            @ApiResponse(responseCode = "404", description = "아이템 없음")
    })
    @PostMapping("/{itemId}/blocks/weekdays")
    ResponseEntity<Void> addBlockedWeekdays(
            @Parameter(description = "대상 아이템 ID", required = true, example = "1")
            @PathVariable("itemId") Long itemId,

            @RequestBody @Valid ItemBlockWeekdayReqDto dto,

            @Parameter(hidden = true) @AuthenticationPrincipal CustomUserDetails customUserDetails
    );

    @Operation(
            summary = "반복 차단 요일 해제",
            description = "등록자가 차단해둔 반복 요일을 해제합니다."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "204", description = "차단 해제 성공"),
            @ApiResponse(responseCode = "403", description = "본인 소유 아이템이 아님"),
            @ApiResponse(responseCode = "404", description = "아이템 없음")
    })
    @DeleteMapping("/{itemId}/blocks/weekdays/{dayOfWeek}")
    ResponseEntity<Void> removeBlockedWeekday(
            @Parameter(description = "대상 아이템 ID", required = true, example = "1")
            @PathVariable("itemId") Long itemId,

            @Parameter(description = "해제할 요일", required = true, example = "TUESDAY")
            @PathVariable("dayOfWeek") DayOfWeek dayOfWeek,

            @Parameter(hidden = true) @AuthenticationPrincipal CustomUserDetails customUserDetails
    );
}
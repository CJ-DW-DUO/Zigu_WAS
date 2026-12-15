package com.zigu.ziguwas.domains.user.api;

import com.zigu.ziguwas.domains.user.dto.auth.request.EmailReqDto;
import com.zigu.ziguwas.domains.user.dto.auth.request.EmailVerifyReqDto;
import com.zigu.ziguwas.domains.user.dto.auth.request.LoginReqDto;
import com.zigu.ziguwas.domains.user.dto.auth.request.NicknameReqDto;
import com.zigu.ziguwas.domains.user.dto.auth.request.PassWordUpdateReqDto;
import com.zigu.ziguwas.domains.user.dto.auth.request.PasswordResetReqDto;
import com.zigu.ziguwas.domains.user.dto.auth.request.SignupReqDto;
import com.zigu.ziguwas.domains.user.dto.auth.request.WithdrawReqDto;
import com.zigu.ziguwas.domains.user.dto.auth.response.LoginResDto;
import com.zigu.ziguwas.domains.user.dto.auth.response.TokenReissueResDto;
import com.zigu.ziguwas.domains.user.dto.auth.response.WithdrawalCheckResDto;
import com.zigu.ziguwas.security.CustomUserDetails;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestBody;

@Tag(name = "Auth API", description = "인증/인가 관련 API 입니다.")
public interface AuthApi {

    @Operation(summary = "이메일 인증코드 발송", description = "회원가입을 위한 이메일 중복 검증 및 인증코드를 발송합니다.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "이메일 전송 성공"),
            @ApiResponse(responseCode = "400", description = "잘못된 이메일 형식",
                    content = @Content(mediaType = "application/json", examples = {
                            @ExampleObject(value = "{\"status\": 400, \"message\": \"이메일 형식을 맞춰주세요\"}")
                    })),
            @ApiResponse(responseCode = "409", description = "이미 가입된 이메일",
                    content = @Content(mediaType = "application/json", examples = {
                            @ExampleObject(value = "{\"status\": 409, \"message\": \"이미 존재하는 이메일입니다.\"}")
                    })),
            @ApiResponse(responseCode = "429", description = "같은 이메일로 1분 안에 다시 요청 / 같은 IP 에서 1시간 30통 초과 / 서버 전체 하루 300통 소진",
                    content = @Content(mediaType = "application/json", examples = {
                            @ExampleObject(name = "재발송 대기", value = "{\"status\": 429, \"message\": \"인증번호는 1분 뒤에 다시 요청할 수 있습니다.\", \"code\": \"VERIFY_CODE_RESEND_TOO_SOON\"}"),
                            @ExampleObject(name = "IP 별 발송 한도", value = "{\"status\": 429, \"message\": \"요청이 너무 많습니다. 잠시 후 다시 시도해 주세요.\", \"code\": \"TOO_MANY_REQUESTS\"}"),
                            @ExampleObject(name = "하루 전체 발송 한도", value = "{\"status\": 429, \"message\": \"오늘 보낼 수 있는 인증 메일이 모두 소진되었습니다. 내일 다시 시도해 주세요.\", \"code\": \"EMAIL_DAILY_LIMIT_EXCEEDED\"}")
                    }))
    })
    ResponseEntity<?> emailCodeSend(@Valid @RequestBody EmailReqDto dto, HttpServletRequest request);


    @Operation(summary = "이메일 인증번호 확인", description = "사용자가 입력한 인증번호가 유효한지 확인합니다.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "인증 성공"),
            @ApiResponse(responseCode = "400", description = "인증번호 불일치 혹은 만료",
                    content = @Content(mediaType = "application/json", examples = {
                            @ExampleObject(value = "{\"status\": 400, \"message\": \"인증 코드가 일치하지 않거나 만료되었습니다.\"}")
                    })),
            @ApiResponse(responseCode = "429", description = "인증번호를 1분에 5번 넘게 틀림 (1분 뒤 다시 시도)",
                    content = @Content(mediaType = "application/json", examples = {
                            @ExampleObject(value = "{\"status\": 429, \"message\": \"인증번호를 너무 많이 틀렸습니다. 1분 뒤에 다시 시도해 주세요.\", \"code\": \"VERIFY_CODE_TOO_MANY_ATTEMPTS\"}")
                    }))
    })
    ResponseEntity<?> emailVerification(@Valid @RequestBody EmailVerifyReqDto dto);


    @Operation(summary = "닉네임 중복 확인", description = "사용 가능한 닉네임인지 중복 여부를 확인합니다.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "사용 가능한 닉네임"),
            @ApiResponse(responseCode = "409", description = "이미 존재하는 닉네임",
                    content = @Content(mediaType = "application/json", examples = {
                            @ExampleObject(value = "{\"status\": 409, \"message\": \"이미 존재하는 닉네임입니다.\"}")
                    }))
    })
    ResponseEntity<?> nicknameCheck(@Valid @RequestBody NicknameReqDto dto);


    @Operation(summary = "회원가입", description = "필요한 정보를 입력받아 신규 회원으로 등록합니다.")
    @ApiResponses({
            @ApiResponse(responseCode = "201", description = "회원가입 성공"),
            @ApiResponse(responseCode = "400", description = "입력값 누락 혹은 형식 오류",
                    content = @Content(mediaType = "application/json", examples = {
                            @ExampleObject(value = "{\"status\": 400, \"message\": \"비밀번호는 필수 입력입니다.\"}")
                    })),
            @ApiResponse(responseCode = "500", description = "회원가입 처리 실패",
                    content = @Content(mediaType = "application/json", examples = {
                            @ExampleObject(value = "{\"status\": 500, \"message\": \"회원가입에 실패하였습니다.\"}")
                    }))
    })
    ResponseEntity<?> signUp(@Valid @RequestBody SignupReqDto dto);


    @Operation(summary = "로그인", description = "이메일과 비밀번호를 통해 로그인을 수행하고 토큰을 발급합니다.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "로그인 성공",
                    content = @Content(mediaType = "application/json",
                            schema = @Schema(implementation = LoginResDto.class),
                            examples = {
                            @ExampleObject(value = """
                                    {
                                        "userId": 1,
                                        "email": "zigu@example.com",
                                        "nickname": "지구헌내기",
                                        "accessToken": "eyJhbGciOiJIUzI1NiJ9...",
                                        "refreshToken": "eyJhbGciOiJIUzI1NiJ9...",
                                        "university": "한동대학교"
                                    }
                                    """)
                    })),
            @ApiResponse(responseCode = "401", description = "로그인 실패 (비밀번호 불일치 등)",
                    content = @Content(mediaType = "application/json", examples = {
                            @ExampleObject(value = "{\"status\": 401, \"message\": \"비밀번호가 일치하지 않습니다.\"}")
                    })),
            @ApiResponse(responseCode = "404", description = "존재하지 않는 사용자",
                    content = @Content(mediaType = "application/json", examples = {
                            @ExampleObject(value = "{\"status\": 404, \"message\": \"해당 사용자를 찾을 수 없습니다.\"}")
                    })),
            @ApiResponse(responseCode = "429", description = "이메일별 5번 실패로 10분 잠김 / 같은 IP 에서 틀린 시도가 10분에 50번 초과. 잠긴 동안은 비밀번호가 맞아도 429",
                    content = @Content(mediaType = "application/json", examples = {
                            @ExampleObject(name = "이메일 잠금", value = "{\"status\": 429, \"message\": \"로그인에 너무 많이 실패해 10분간 잠겼습니다. 잠시 후 다시 시도해 주세요.\", \"code\": \"LOGIN_LOCKED\"}"),
                            @ExampleObject(name = "IP 별 실패 한도", value = "{\"status\": 429, \"message\": \"요청이 너무 많습니다. 잠시 후 다시 시도해 주세요.\", \"code\": \"TOO_MANY_REQUESTS\"}")
                    }))
    })
    ResponseEntity<?> login(@Valid @RequestBody LoginReqDto dto, HttpServletResponse res, HttpServletRequest request);

    @Operation(summary = "액세스 토큰 재발급", description = "쿠키에 담긴 리프레시 토큰을 검증하여 새로운 액세스 토큰과 리프레시 토큰을 재발급합니다.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "재발급 성공",
                    content = @Content(mediaType = "application/json",
                            schema = @Schema(implementation = TokenReissueResDto.class),
                            examples = {
                            @ExampleObject(value = """
                                    {
                                        "accessToken": "eyJhbGciOiJIUzI1NiJ9..."
                                    }
                                    """)
                    })),
            @ApiResponse(responseCode = "400", description = "리프레시 토큰 만료 혹은 파싱 실패",
                    content = @Content(mediaType = "application/json", examples = {
                            @ExampleObject(value = "{\"status\": 400, \"message\": \"토큰 만료 혹은 파싱 에러\"}")
                    })),
            @ApiResponse(responseCode = "401", description = "access 토큰 오용 또는 로그아웃/탈퇴 등으로 무효화된 리프레시 토큰",
                    content = @Content(mediaType = "application/json", examples = {
                            @ExampleObject(value = "{\"status\": 401, \"message\": \"인증 정보가 올바르지 않습니다.\"}")
                    })),
            @ApiResponse(responseCode = "403", description = "리프레시 토큰 쿠키 없음",
                    content = @Content(mediaType = "application/json", examples = {
                            @ExampleObject(value = "{\"status\": 403, \"message\": \"인증 토큰이 존재하지 않습니다.\"}")
                    })),
            @ApiResponse(responseCode = "404", description = "토큰 정보에 해당하는 사용자를 찾을 수 없음",
                    content = @Content(mediaType = "application/json", examples = {
                            @ExampleObject(value = "{\"status\": 404, \"message\": \"사용자를 찾을 수 없습니다.\"}")
                    }))
    })
    ResponseEntity<?> reissue(HttpServletRequest request, HttpServletResponse res);

    @Operation(summary = "로그아웃", description = "현재 액세스 토큰을 블랙리스트에 등록하고 리프레시 토큰을 삭제합니다.")
    @ApiResponses({
            @ApiResponse(responseCode = "204", description = "로그아웃 성공"),
            @ApiResponse(responseCode = "401", description = "인증 실패",
                    content = @Content(mediaType = "application/json", examples = {
                            @ExampleObject(value = "{\"status\": 401, \"message\": \"인증되지 않은 사용자 입니다.\"}")
                    }))
    })
    ResponseEntity<Void> logout(
            @Parameter(hidden = true) @AuthenticationPrincipal CustomUserDetails customUserDetails,
            HttpServletRequest request
    );

    @Operation(summary = "비밀번호 재설정 인증코드 발송", description = "가입된 이메일인지 확인 후 비밀번호 재설정을 위한 인증코드를 발송합니다.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "이메일 전송 성공"),
            @ApiResponse(responseCode = "400", description = "잘못된 이메일 형식",
                    content = @Content(mediaType = "application/json", examples = {
                            @ExampleObject(value = "{\"status\": 400, \"message\": \"이메일 형식을 맞춰주세요\"}")
                    })),
            @ApiResponse(responseCode = "404", description = "가입되지 않은 이메일",
                    content = @Content(mediaType = "application/json", examples = {
                            @ExampleObject(value = "{\"status\": 404, \"message\": \"사용자를 찾을 수 없습니다.\"}")
                    })),
            @ApiResponse(responseCode = "429", description = "같은 이메일로 1분 안에 다시 요청 / 같은 IP 에서 1시간 30통 초과 / 서버 전체 하루 300통 소진",
                    content = @Content(mediaType = "application/json", examples = {
                            @ExampleObject(name = "재발송 대기", value = "{\"status\": 429, \"message\": \"인증번호는 1분 뒤에 다시 요청할 수 있습니다.\", \"code\": \"VERIFY_CODE_RESEND_TOO_SOON\"}"),
                            @ExampleObject(name = "IP 별 발송 한도", value = "{\"status\": 429, \"message\": \"요청이 너무 많습니다. 잠시 후 다시 시도해 주세요.\", \"code\": \"TOO_MANY_REQUESTS\"}"),
                            @ExampleObject(name = "하루 전체 발송 한도", value = "{\"status\": 429, \"message\": \"오늘 보낼 수 있는 인증 메일이 모두 소진되었습니다. 내일 다시 시도해 주세요.\", \"code\": \"EMAIL_DAILY_LIMIT_EXCEEDED\"}")
                    }))
    })
    ResponseEntity<?> passwordResetEmailSend(@Valid @RequestBody EmailReqDto dto, HttpServletRequest request);

    @Operation(summary = "비밀번호 재설정 인증번호 확인", description = "사용자가 입력한 인증번호가 유효한지 확인합니다. 성공 시 바로 새 비밀번호를 반영할 수 있는 상태가 됩니다.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "인증 성공"),
            @ApiResponse(responseCode = "400", description = "인증번호 불일치",
                    content = @Content(mediaType = "application/json", examples = {
                            @ExampleObject(value = "{\"status\": 400, \"message\": \"인증코드가 일치하지 않습니다.\"}")
                    })),
            @ApiResponse(responseCode = "404", description = "인증코드 미발급 혹은 만료",
                    content = @Content(mediaType = "application/json", examples = {
                            @ExampleObject(value = "{\"status\": 404, \"message\": \"인증코드를 발급하지 않은 이메일 입니다.\"}")
                    })),
            @ApiResponse(responseCode = "429", description = "인증번호를 1분에 5번 넘게 틀림 (1분 뒤 다시 시도)",
                    content = @Content(mediaType = "application/json", examples = {
                            @ExampleObject(value = "{\"status\": 429, \"message\": \"인증번호를 너무 많이 틀렸습니다. 1분 뒤에 다시 시도해 주세요.\", \"code\": \"VERIFY_CODE_TOO_MANY_ATTEMPTS\"}")
                    }))
    })
    ResponseEntity<?> passwordResetEmailVerify(@Valid @RequestBody EmailVerifyReqDto dto);

    @Operation(summary = "비밀번호 재설정", description = "이메일 인증이 완료된 상태에서 새 비밀번호로 즉시 변경합니다.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "비밀번호 재설정 성공"),
            @ApiResponse(responseCode = "401", description = "이메일 인증 미완료 혹은 새 비밀번호 확인 불일치",
                    content = @Content(mediaType = "application/json", examples = {
                            @ExampleObject(value = "{\"status\": 401, \"message\": \"해당 이메일은 인증되지 않았습니다.\"}")
                    })),
            @ApiResponse(responseCode = "404", description = "가입되지 않은 이메일",
                    content = @Content(mediaType = "application/json", examples = {
                            @ExampleObject(value = "{\"status\": 404, \"message\": \"사용자를 찾을 수 없습니다.\"}")
                    }))
    })
    ResponseEntity<?> resetPassword(@Valid @RequestBody PasswordResetReqDto dto);

    @Operation(
            summary = "비밀번호 변경",
            description = "현재 비밀번호와 대조하여 일치할 경우 새로운 비밀번호로 업데이트합니다."
    )
    @ApiResponses({
            @ApiResponse(
                    responseCode = "200",
                    description = "비밀번호 변경 성공"
            ),
            @ApiResponse(
                    responseCode = "401",
                    description = "인증 실패 및 비밀번호 검증 오류",
                    content = @Content(examples = {
                            @ExampleObject(name = "기존 비밀번호 불일치", value = """
                            { "status": 401, "message": "기존 비밀번호와 입력하신 비밀번호는 일치하지 않습니다." }
                            """),
                            @ExampleObject(name = "새 비밀번호 확인 불일치", value = """
                            { "status": 401, "message": "새로운 비밀번호와 일치하지 않습니다." }
                            """),
                            @ExampleObject(name = "기존 비밀번호와 동일", value = """
                            { "status": 401, "message": "새로운 비밀번호와 기존비밀번호가 동일합니다." }
                            """)
                    })
            ),
            @ApiResponse(
                    responseCode = "404",
                    description = "사용자 정보 없음",
                    content = @Content(examples = @ExampleObject(value = """
                    { "status": 404, "message": "사용자를 찾을 수 없습니다." }
                    """))
            )
    })
    ResponseEntity<Void> updatePassword(
            @Parameter(hidden = true) @AuthenticationPrincipal CustomUserDetails customUserDetails,
            @Valid @RequestBody PassWordUpdateReqDto reqDto
    );

    @Operation(summary = "탈퇴 전 상태 체크", description = "유저가 참여 중인 진행 중 거래(IN_PROGRESS) 유무를 확인합니다.")
    @ApiResponses(value = {
            @ApiResponse(
                    responseCode = "200",
                    description = "조회 성공 (결과에 따라 canWithdraw가 true/false로 나뉨)",
                    content = @Content(
                            mediaType = "application/json",
                            schema = @Schema(implementation = WithdrawalCheckResDto.class),
                            examples = {
                                    @ExampleObject(
                                            name = "탈퇴 가능 케이스",
                                            value = "{\"canWithdraw\": true, \"ongoingCount\": 0, \"ongoingTrades\": []}",
                                            description = "진행 중인 거래가 없어 즉시 탈퇴 사유 입력 화면으로 이동 가능"
                                    ),
                                    @ExampleObject(
                                            name = "탈퇴 불가 케이스",
                                            value = "{\"canWithdraw\": false, \"ongoingCount\": 1, \"ongoingTrades\": [{\"tradeId\": 1, \"itemId\": 10, \"renterId\": 2, \"lesseeId\": 5, \"title\": \"아이템 제목\", \"status\": \"IN_PROGRESS\", \"price\": 10000, \"representativeImageUrl\": \"url\"}]}",
                                            description = "진행 중인 거래가 있어 리스트 화면을 보여줘야 함"
                                    )
                            }
                    )
            ),
            @ApiResponse(responseCode = "401", description = "인증 토큰이 없거나 유효하지 않음")
    })
    @GetMapping("/delcheck")
    ResponseEntity<WithdrawalCheckResDto> checkWithdrawal(
            @AuthenticationPrincipal CustomUserDetails customUserDetails
    );

    @Operation(summary = "회원 탈퇴", description = "사유를 입력받아 회원 탈퇴를 진행합니다. 진행 중인 거래가 있으면 실패합니다.")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "204", description = "탈퇴 성공"),
            @ApiResponse(responseCode = "400", description = "진행 중인 거래 존재",
                    content = @Content(examples = @ExampleObject(value = "{\"status\": 400, \"message\": \"진행중인 거래가 있습니다.\"}"))),
            @ApiResponse(responseCode = "401", description = "인증 실패",
                    content = @Content(examples = @ExampleObject(value = "{\"status\": 401, \"message\": \"인증되지 않은 사용자 입니다.\"}"))),
            @ApiResponse(responseCode = "404", description = "유저 정보 없음",
                    content = @Content(examples = @ExampleObject(value = "{\"status\": 404, \"message\": \"사용자를 찾을 수 없습니다.\"}")))
    })
    @DeleteMapping
    ResponseEntity<Void> withdraw(
            @AuthenticationPrincipal CustomUserDetails customUserDetails,
            @RequestBody WithdrawReqDto requestDto,
            HttpServletRequest request
    );
}

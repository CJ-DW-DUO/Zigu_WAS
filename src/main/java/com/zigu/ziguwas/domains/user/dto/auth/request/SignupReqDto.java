package com.zigu.ziguwas.domains.user.dto.auth.request;

import com.zigu.ziguwas.domains.user.entity.Gender;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import lombok.Data;

@Data
public class SignupReqDto {

    @Schema(description = "사용자 이메일", example = "zigu@example.com")
    @Email(message = "이메일 형식을 맞춰주세요")
    @NotBlank(message = "이메일은 필수 입력입니다.")
    private String email;

    @Schema(description = "사용자 이름(실명, 중복 허용)", example = "홍길동")
    @NotBlank(message = "이름은 필수 입력입니다.")
    private String nickname;

    @Schema(description = "학번 (학교가 부여한 학생번호 전체, 숫자 7~10자리)", example = "20261234")
    @Pattern(regexp = "^\\d{7,10}$", message = "학번은 7~10자리 숫자로 입력해주세요.")
    private String studentNumber;

    @Schema(description = "성별 (MALE, FEMALE)", example = "MALE")
    private Gender gender;

    @Schema(description = "프로필에 성별 표시 여부", example = "false")
    private boolean genderVisible;

    @Schema(description = "비밀번호 (영문, 숫자, 특수문자 조합 8~16자)", example = "zigu1234!")
    @NotBlank(message = "비밀번호는 필수 입력입니다.")
    @Pattern(regexp = "^(?=.*[A-Za-z])(?=.*\\d)(?=.*[^A-Za-z0-9]).{8,16}$", message = "영문, 숫자, 특수문자 조합 8~16자로 입력해 주세요.")
    private String password;

    @Schema(description = "무시됨 (호환을 위해 칸만 남김). 가입 때 보내도 저장하지 않으며, 프로필 사진은 가입 뒤 프로필 수정 API 로 올린다.", example = "https://s3.ap-northeast-2.amazonaws.com/bucket/profile.jpg")
    private String profileImageUrl;

    @Schema(description = "약관 동의 여부 (동의해야 가입 가능)", example = "true")
    @AssertTrue(message = "약관에 동의해야 합니다.")
    private boolean termsAgreed;

}

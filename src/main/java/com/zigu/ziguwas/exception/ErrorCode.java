package com.zigu.ziguwas.exception;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

@Getter
@RequiredArgsConstructor
public enum ErrorCode {

    // 유저 관련
    USER_CREATE_FAILED(500, "사용자 생성에 실패하였습니다."),
    USER_NOT_FOUND(404,"사용자를 찾을 수 없습니다."),
    MISS_USER_ID(400, "해당 유저 ID를 입력하지 않았습니다."),

    // 인증 관련
    USER_NOT_CERTIFIED(401, "인증되지 않은 사용자 입니다."),
    UNAUTHORIZED_ACCESS(403, "허용되지 않은 접근입니다." ),
    TOKEN_NOT_FOUND(403, "인증 토큰이 존재하지 않습니다."),
    UNAUTHENTICATED_ACCESS(401, "인증 정보가 올바르지 않습니다."),
    NOT_MATCHED_UNIV_EMAIL(404, "해당 이메일은 대학 리스트에 존재하지 않습니다."),
    EMAIL_CONFLICTED(409, "해당 이메일은 이미 가입되어 있습니다."),
    EMAIL_SEND_FAILED(500, "이메일 전송에 실패하였습니다."),
    EMAIL_NOT_VERIFIED(401, "해당 이메일은 인증되지 않았습니다."),
    VERIFY_CODE_NOT_FOUND(404, "인증코드를 발급하지 않은 이메일 입니다."),
    VERIFY_CODE_NOT_MATCHED(400, "인증코드가 일치하지 않습니다."),
    VERIFY_CODE_RESEND_TOO_SOON(429, "인증번호는 1분 뒤에 다시 요청할 수 있습니다."),
    VERIFY_CODE_TOO_MANY_ATTEMPTS(429, "인증번호를 너무 많이 틀렸습니다. 1분 뒤에 다시 시도해 주세요."),
    NICKNAME_CONFLICT(409, "이미 사용중인 닉네임입니다."),
    INCORRECT_PASSWORD(401, "비밀번호가 일치하지 않습니다."),
    INVALID_OLD_PASSWORD(401, "기존 비밀번호와 입력하신 비밀번호는 일치하지 않습니다." ),
    PASSWORD_MISMATCH(401, "새로운 비밀번호와 일치하지 않습니다." ),
    SAME_AS_OLD_PASSWORD(401, "새로운 비밀번호와 기존비밀번호가 동일합니다." ),
    INVALID_STUDENT_NUMBER(400, "학번은 7~10자리 숫자로 입력해주세요."),
    BLACKLIST_TOKEN(401, "탈퇴하거나 로그아웃 된 access token 입니다." ),
    JWT_TOKEN_PARSING_ERROR(400, "토큰 만료 혹은 파싱 에러"),
    WITHDRAW_ACTIVE_TRADE_EXISTS(400, "진행중인 거래가 있습니다."),

    // 요청 횟수 제한 관련
    TOO_MANY_REQUESTS(429, "요청이 너무 많습니다. 잠시 후 다시 시도해 주세요."),
    LOGIN_LOCKED(429, "로그인에 너무 많이 실패해 10분간 잠겼습니다. 잠시 후 다시 시도해 주세요."),
    EMAIL_DAILY_LIMIT_EXCEEDED(429, "오늘 보낼 수 있는 인증 메일이 모두 소진되었습니다. 내일 다시 시도해 주세요."),

    // 대학 관련
    UNIVERSITY_NOT_FOUND(404, "해당 대학교는 존재하지 않습니다."),
    DIFFERENT_UNIVERSITY_ACCESS(403, "해당 대학에 대한 권한이 없습니다."),

    // 기타 관련
    INTERNAL_SERVER_ERROR(500, "내부 서버 오류입니다."),

    // 아이템 관련
    ITEM_NOT_FOUND(404, "아이템을 찾을 수 없습니다." ),
    ITEM_ALREADY_RENTING(400, "이미 해당 매물은 대여중입니다."),
    ITEM_NOT_RENTING(400, "해당 매물이 현재 대여중이지 않습니다."),
    WITHDRAWN_USER_ITEM(404, "탈퇴한 작성자의 매물 게시글은 상세 정보를 확인할 수 없습니다."),
    DELETED_ITEM(404, "이미 삭제된 item입니다."),
    INVALID_DESIRED_PERIOD(400, "희망 대여 기간이 올바르지 않습니다."),
    INVALID_PREFERRED_HOURS(400, "거래 희망 시간을 1개 이상 선택해 주세요. (0~23시)"),

    // 거래 관련
    TRADE_NOT_FOUND(404, "해당 거래내역을 찾을 수 없습니다." ),
    RENTER_NOT_MATCHED(400, "로그인정보와 임대인정보가 일치하지 않습니다."),
    TRADE_STATUS_NOT_REQUESTED(400, "거래가 요청상태가 아닙니다."),
    TRADE_STATUS_NOT_INPROGRESSED(400, "거래가 대여중 상태가 아닙니다."),
    SELF_TRADE_NOT_ALLOWED(400, "자기 자신의 물건을 빌릴 수 없습니다."),
    ACTIVE_TRADE_EXISTS(400, "진행중인 거래가 있습니다." ),
    TRADE_PERIOD_CONFLICT(409, "선택한 기간은 이미 대여 중입니다."),
    TRADE_PAST_DATE(400, "지난 날짜로는 대여를 신청할 수 없습니다."),
    BLOCKED_USER_TRADE(403, "차단 관계인 사용자와는 거래할 수 없습니다."),
    INVALID_POST_TYPE(400, "해당 게시글 유형에서는 처리할 수 없는 요청입니다."),
    SELF_PROPOSAL_NOT_ALLOWED(400, "자신의 요청글에는 제안할 수 없습니다."),
    REQUESTER_NOT_MATCHED(400, "로그인정보와 요청글 작성자 정보가 일치하지 않습니다."),
    TRADE_ROLE_NOT_ALLOWED(403, "이 거래에서 할 수 없는 동작입니다."),
    TRADE_STATUS_NOT_ALLOWED(400, "지금 거래 상태에서는 할 수 없는 동작입니다."),
    TRADE_REQUEST_EXPIRED(400, "시작일이 지난 신청은 수락할 수 없습니다."),
    INVALID_APPOINTMENT(400, "약속 정보가 올바르지 않습니다. 시각은 지금 이후부터 반납일까지, 장소는 100자 이내로 입력해 주세요."),
    INVALID_CANCEL_REASON(400, "취소 사유가 올바르지 않습니다."),

    // 등록자 대여 불가 차단 관련
    PAST_DATE_NOT_BLOCKABLE(400, "지난 날짜는 차단할 수 없습니다."),
    INVALID_DATE_RANGE(400, "종료일은 시작일보다 빠를 수 없습니다."),
    DATE_RANGE_TOO_LONG(400, "조회 기간은 최대 366일을 넘을 수 없습니다."),

    // 아이템 이미지 관련
    IMAGE_NOT_FOUND(404, "이미지를 찾을 수 없습니다." ),
    IMAGE_NOT_BELONG_TO_ITEM(400, "해당 item에 속하지않은 image 입니다." ),

    // 채팅 관련
    CHATROOM_NOT_CREATED(500, "채팅방이 만들어지지 않았습니다."),
    CHATROOM_NOT_FOUND(404, "해당 채팅방은 존재하지 않습니다."),
    CHATMATE_NOT_FOUND(404, "채팅방 상대를 찾을 수 없습니다."),
    CHAT_MESSAGE_NOT_FOUND(404, "채팅 메시지를 찾을 수 없습니다"),
    CHAT_PARTICIPANT_NOT_FOUND(404, "채팅방 참여자를 찾을 수 없습니다."),
    CHATROOM_ALREADY_EXISTS(409, "해당 물품에 대한 채팅방이 이미 존재합니다."),
    INVALID_MESSAGE(400, "유효하지 않은 메시지입니다."),
    ALREADY_LEFT_CHATROOM(400, "이미 나간 채팅방입니다."),
    INVALID_CHAT_RECEIVER(400, "채팅 대상자가 올바르지 않습니다."),
    BLOCKED_USER_CHAT(403, "차단된 사용자와는 채팅할 수 없습니다."),

    // 알림 관련
    NOTIFICATION_NOT_FOUND(404, "해당 알림을 찾을 수 없습니다."),
    NOTIFICATION_USER_NOT_MATCHED(400, "알림 수신자와 로그인 정보가 일치하지 않습니다."),

    // 파일 관련
    FILE_UPLOAD_FAIL(400, "파일업로드 실패"),
    INVALID_FILE_TYPE(400, "지원하지 않는 파일 형식입니다. (jpg, png, webp, gif, heic, heif 이미지만 가능)"),
    FILE_SIZE_EXCEEDED(400, "파일 크기가 너무 큽니다."),
    TOO_MANY_FILES(400, "사진은 한 번에 최대 5장까지 올릴 수 있습니다."),
    FAIL_DELETE_FILE(400, "파일 삭제 실패" ),

    // 검색 관련
    SEARCH_HISTORY_NOT_FOUND(404, "검색기록이 존재하지 않습니다."),

    // 신고 관련
    SELF_REPORT_NOT_ALLOWED(400, "본인이 등록한 물건 게시글은 신고할 수 없습니다."),
    ALREADY_REPORTED_ITEM(400, "이미 신고 접수된 게시글입니다."),

    // 차단 관련
    SELF_BLOCK_NOT_ALLOWED(400, "자기 자신을 차단할 수 없습니다."),
    ALREADY_BLOCKED_USER(409, "이미 차단한 사용자입니다."),
    BLOCK_NOT_FOUND(404, "차단 내역을 찾을 수 없습니다."),
    BLOCKED_ITEM_ACCESS(403, "차단한 사용자의 게시글은 조회할 수 없습니다."),
    BLOCKED_USER_ACCESS(403, "차단된 사용자와는 채팅할 수 없습니다.");

    private final int status;
    private final String message;
}

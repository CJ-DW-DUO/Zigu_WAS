package com.zigu.ziguwas.domains.chat.dto.response;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

@Getter
@Builder
@AllArgsConstructor
@NoArgsConstructor
public class ChatRoomItemAndTradeInfoResDto {

    // 채팅방 ID
    private String chatroomId;

    // 물건 ID
    private Long itemId;

    // 물건 게시글 제목
    private String itemTitle;

    // 물건 일일 가격
    private Long itemPrice;

    // 물건 이미지 URL
    private String imageUrl;

    // 게시글 유형 (SUPPLY: 빌려드려요, DEMAND: 빌려주세요)
    private String postType;

    // 사용자 역할 (RENTER, RENTEE). 게시글 유형과 무관하게 물건을 빌려주는 쪽이 RENTER이다.
    private String userRole;

    // 거래 상태
    private String tradeStatus;

    // 아래 칸은 약속 카드용이다. 거래가 없으면(NO_TRADE) null 이고, overdue 는 false, myActions 는 빈 목록이다.

    // 거래 ID (버튼 API 호출에 사용)
    private Long tradeId;

    // 대여 시작일·반납일
    private LocalDate tradeStartDate;
    private LocalDate tradeEndDate;

    // 약속 시각(UTC, 확정 전 null)·장소
    private LocalDateTime appointmentAt;
    private String appointmentPlace;

    // 물건 전달 완료·'반납했어요' 시각(UTC)
    private LocalDateTime handedOverAt;
    private LocalDateTime returnReportedAt;

    // 연체 여부
    private boolean overdue;

    // 취소 사유 코드·이름·직접 입력 내용
    private String cancelReason;
    private String cancelReasonLabel;
    private String cancelReasonDetail;

    // 취소한 사람이 조회자인지 (취소가 아니거나 자동 종료면 null)
    private Boolean canceledByMe;

    // 조회자가 글쓴이인지. boolean 으로 두면 JSON 이름이 "author" 가 되어 Boolean 으로 둔다
    private Boolean isAuthor;

    // 조회자가 지금 누를 수 있는 버튼 (TradeAction 이름)
    private List<String> myActions;

}

package com.zigu.ziguwas.domains.trade.controller;

import com.zigu.ziguwas.domains.trade.api.TradeApi;
import com.zigu.ziguwas.domains.trade.dto.request.TradeAppointmentReqDto;
import com.zigu.ziguwas.domains.trade.dto.request.TradeCancelReqDto;
import com.zigu.ziguwas.domains.trade.dto.request.TradeOfferReqDto;
import com.zigu.ziguwas.domains.trade.dto.request.TradeProposeReqDto;
import com.zigu.ziguwas.domains.trade.dto.response.TradeCancelReasonResDto;
import com.zigu.ziguwas.domains.trade.entity.TradeCancelReason;
import com.zigu.ziguwas.domains.trade.service.TradeService;
import com.zigu.ziguwas.security.CustomUserDetails;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
import java.util.Arrays;
import java.util.List;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1/trades")
public class TradeController implements TradeApi {

    private final TradeService tradeService;

    /**
     * 거래 제안 API
     *
     * @param details 임차예정인 로그인 정보
     * @param dto 매물ID, 대여시작일, 대여 종료일
     * @return 만들어진 거래 정보
     */
    @PostMapping
    public ResponseEntity<?> tradeOffer(
            @AuthenticationPrincipal CustomUserDetails details,
            @RequestBody @Valid TradeOfferReqDto dto
    ){
        return ResponseEntity.created(URI.create("/api/v1/trades/" +
                tradeService.tradeOffer(details, dto))).build();
    }

    /**
     * 요청글 대여 제안 API
     *
     * @param details 물건을 빌려주려는 공급자 로그인 정보
     * @param dto 요청글(아이템)ID
     * @return 만들어진 거래 정보
     */
    @PostMapping("/proposals")
    public ResponseEntity<?> proposeToDemand(
            @AuthenticationPrincipal CustomUserDetails details,
            @RequestBody @Valid TradeProposeReqDto dto
    ){
        return ResponseEntity.created(URI.create("/api/v1/trades/" +
                tradeService.proposeToDemand(details, dto))).build();
    }

    /**
     * 대여 제안 수락 API
     *
     * 공급글은 임대인이, 요청글은 요청글 작성자(임차인)가 수락한다.
     *
     * @param details 수락 권한자 로그인 정보
     * @param tradeId 거래ID
     * @return 성공여부
     */
    @PostMapping("/{tradeId}/accept")
    public ResponseEntity<?> approveTrade(
            @AuthenticationPrincipal CustomUserDetails details,
            @PathVariable Long tradeId
    ){
        // 거래 승인 true 매개변수 전달
        tradeService.offerResponse(details, tradeId, true);
        return ResponseEntity.ok().build();
    }

    /**
     * 대여 제안 거절 API
     *
     * @param details 임대인 로그인 정보
     * @param tradeId 거래ID
     * @return 성공여부
     */
    @PostMapping("/{tradeId}/reject")
    public ResponseEntity<?> rejectTrade(
            @AuthenticationPrincipal CustomUserDetails details,
            @PathVariable Long tradeId
    ){
        // 거래 승인 false(거절) 매개변수 전달
        tradeService.offerResponse(details, tradeId, false);
        return ResponseEntity.ok().build();
    }


    /**
     * 대여 반납 확인 API
     *
     * 임대인이 물건을 받는 즉시 반납 확인
     *
     * @param details 임대인 로그인 정보
     * @param tradeId 거래ID
     * @return 성공여부
     */
    @PostMapping("/{tradeId}/return")
    public ResponseEntity<?> returnTradeCheck(
            @AuthenticationPrincipal CustomUserDetails details,
            @PathVariable Long tradeId
    ){
        tradeService.returnTradeCheck(details, tradeId);
        return ResponseEntity.ok().build();
    }

    /**
     * 신청 철회 API (수락 전, 신청한 사람)
     */
    @PostMapping("/{tradeId}/withdraw")
    public ResponseEntity<?> withdraw(
            @AuthenticationPrincipal CustomUserDetails details,
            @PathVariable Long tradeId
    ){
        tradeService.withdraw(details, tradeId);
        return ResponseEntity.ok().build();
    }

    /**
     * 약속 확정·수정 API (글쓴이)
     */
    @PutMapping("/{tradeId}/appointment")
    public ResponseEntity<?> setAppointment(
            @AuthenticationPrincipal CustomUserDetails details,
            @PathVariable Long tradeId,
            @RequestBody TradeAppointmentReqDto dto
    ){
        tradeService.setAppointment(details, tradeId, dto);
        return ResponseEntity.ok().build();
    }

    /**
     * 물건 전달 완료 API (빌려주는 사람)
     */
    @PostMapping("/{tradeId}/hand-over")
    public ResponseEntity<?> handOver(
            @AuthenticationPrincipal CustomUserDetails details,
            @PathVariable Long tradeId
    ){
        tradeService.handOver(details, tradeId);
        return ResponseEntity.ok().build();
    }

    /**
     * 사유 취소 API (수락 후 전달 전, 거래 당사자)
     */
    @PostMapping("/{tradeId}/cancel")
    public ResponseEntity<?> cancel(
            @AuthenticationPrincipal CustomUserDetails details,
            @PathVariable Long tradeId,
            @RequestBody TradeCancelReqDto dto
    ){
        tradeService.cancel(details, tradeId, dto);
        return ResponseEntity.ok().build();
    }

    /**
     * 반납했어요 API (빌린 사람)
     */
    @PostMapping("/{tradeId}/return-report")
    public ResponseEntity<?> reportReturn(
            @AuthenticationPrincipal CustomUserDetails details,
            @PathVariable Long tradeId
    ){
        tradeService.reportReturn(details, tradeId);
        return ResponseEntity.ok().build();
    }

    /**
     * 아직 못 받았어요 API (빌려주는 사람)
     */
    @PostMapping("/{tradeId}/return-dispute")
    public ResponseEntity<?> disputeReturn(
            @AuthenticationPrincipal CustomUserDetails details,
            @PathVariable Long tradeId
    ){
        tradeService.disputeReturn(details, tradeId);
        return ResponseEntity.ok().build();
    }

    /**
     * 취소 사유 목록 API
     */
    @GetMapping("/cancel-reasons")
    public ResponseEntity<List<TradeCancelReasonResDto>> getCancelReasons(){
        return ResponseEntity.ok(Arrays.stream(TradeCancelReason.values())
                .map(TradeCancelReasonResDto::from)
                .toList());
    }

}

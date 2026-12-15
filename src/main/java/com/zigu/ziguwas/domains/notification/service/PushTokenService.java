package com.zigu.ziguwas.domains.notification.service;

import com.zigu.ziguwas.domains.notification.dto.request.PushTokenRegisterReqDto;
import com.zigu.ziguwas.domains.notification.entity.PushToken;
import com.zigu.ziguwas.domains.notification.repository.PushTokenRepository;
import com.zigu.ziguwas.domains.user.entity.User;
import com.zigu.ziguwas.domains.user.repository.UserRepository;
import com.zigu.ziguwas.exception.CustomException;
import com.zigu.ziguwas.exception.ErrorCode;
import com.zigu.ziguwas.kv.RateLimiter;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionOperations;

import java.util.List;

@Slf4j
@Service
@RequiredArgsConstructor
public class PushTokenService {

    // 사용자당 등록할 수 있는 기기(토큰) 수. 넘으면 가장 오래된 것부터 지운다.
    static final int MAX_TOKENS_PER_USER = 5;
    // 등록 호출은 사용자당 1시간에 20번까지 (다른 사람의 토큰을 찍어서 넣어 보는 시도를 막는다)
    private static final String REGISTER_PREFIX = "PUSHREG:";
    private static final int MAX_REGISTER_PER_HOUR = 20;
    private static final long REGISTER_WINDOW_MS = 60 * 60 * 1000L;

    private final PushTokenRepository pushTokenRepository;
    private final UserRepository userRepository;
    private final RateLimiter rateLimiter;
    private final TransactionOperations transactionOperations;

    /**
     * 푸시 토큰을 등록합니다.
     * 이미 등록된 토큰이면(같은 기기 재로그인 등) 새로 만들지 않고 소유자/플랫폼만 갱신합니다.
     * 다른 사용자가 쓰던 토큰이면 그 사용자에게서 떼어 오고(공용 기기에서 다른 계정으로 로그인한 경우) 누구에게서 누구로 넘어갔는지 로그를 남깁니다.
     * 한 사용자가 가질 수 있는 토큰은 {@value #MAX_TOKENS_PER_USER}개이고, 넘으면 가장 오래된 것부터 지웁니다.
     *
     * @param userId 로그인 사용자 ID
     * @param dto 등록할 토큰 정보
     */
    public void register(Long userId, PushTokenRegisterReqDto dto) {
        // 횟수 세기는 트랜잭션 밖에서 먼저 한다. 안에서 하면 기록이 커밋 전까지 다른 요청에 안 보여 동시 요청이 덮어쓰고, 예외로 롤백되면 횟수도 사라진다.
        if (!rateLimiter.tryAcquire(REGISTER_PREFIX + userId, MAX_REGISTER_PER_HOUR, REGISTER_WINDOW_MS)) {
            throw new CustomException(ErrorCode.TOO_MANY_REQUESTS);
        }

        transactionOperations.executeWithoutResult(status -> saveToken(userId, dto));
    }

    private void saveToken(Long userId, PushTokenRegisterReqDto dto) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new CustomException(ErrorCode.USER_NOT_FOUND));

        pushTokenRepository.findByToken(dto.getToken())
                .ifPresentOrElse(
                        existing -> {
                            Long previousOwnerId = existing.getUser().getId();
                            if (!previousOwnerId.equals(userId)) {
                                log.info("푸시 토큰 소유자 변경. from={} to={} tokenId={}", previousOwnerId, userId, existing.getId());
                            }
                            existing.reassign(user, dto.getPlatform());
                        },
                        () -> pushTokenRepository.save(PushToken.create(user, dto.getToken(), dto.getPlatform()))
                );

        trimOldTokens(userId, dto.getToken());
    }

    /**
     * 사용자의 토큰이 상한을 넘으면 방금 등록한 것을 빼고 가장 오래된 것부터 지웁니다.
     * ponytail: 동시에 등록하면 잠깐 상한을 넘을 수 있고 다음 등록 때 정리된다. 엄격히 막으려면 사용자 행을 잠근다.
     */
    private void trimOldTokens(Long userId, String justRegistered) {
        List<PushToken> tokens = pushTokenRepository.findAllByUserIdOrderByIdAsc(userId);
        int excess = tokens.size() - MAX_TOKENS_PER_USER;

        for (PushToken token : tokens) {
            if (excess <= 0) {
                break;
            }
            if (!token.getToken().equals(justRegistered)) {
                pushTokenRepository.delete(token);
                excess--;
            }
        }
    }

    /**
     * 로그아웃/토큰 무효화 시 본인 소유 토큰을 삭제합니다.
     * 이미 삭제되었거나 존재하지 않는 토큰이어도 에러 없이 무시합니다(멱등 처리).
     *
     * @param userId 로그인 사용자 ID
     * @param token 삭제할 토큰
     */
    @Transactional
    public void delete(Long userId, String token) {
        pushTokenRepository.deleteByTokenAndUserId(token, userId);
    }

    /**
     * Expo가 더 이상 유효하지 않다고 응답한(DeviceNotRegistered) 토큰을 삭제합니다.
     *
     * 반드시 별도 빈을 통해 호출되어야 합니다. 알림 발송은 트랜잭션이 이미 끝난
     * AFTER_COMMIT 리스너 안에서 실행되기 때문에, 이 메서드 자체가 새 트랜잭션을 열어야
     * 삭제 쿼리가 정상적으로 실행됩니다(같은 클래스 안에서 self-invocation으로 호출하면
     * 프록시를 안 거쳐서 @Transactional이 적용되지 않으니 주의).
     *
     * @param token 삭제할 토큰
     */
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.REQUIRES_NEW)
    public void deleteInvalidToken(String token) {
        pushTokenRepository.deleteByToken(token);
    }
}

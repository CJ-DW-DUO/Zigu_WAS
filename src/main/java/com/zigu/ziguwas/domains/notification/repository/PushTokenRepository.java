package com.zigu.ziguwas.domains.notification.repository;

import com.zigu.ziguwas.domains.notification.entity.PushToken;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface PushTokenRepository extends JpaRepository<PushToken, Long> {

    Optional<PushToken> findByToken(String token);

    List<PushToken> findAllByUserId(Long userId);

    // 오래 등록된 순서 (사용자당 상한을 넘을 때 앞에서부터 지운다)
    List<PushToken> findAllByUserIdOrderByIdAsc(Long userId);

    void deleteByTokenAndUserId(String token, Long userId);

    void deleteByToken(String token);

    void deleteByUserId(Long userId);
}

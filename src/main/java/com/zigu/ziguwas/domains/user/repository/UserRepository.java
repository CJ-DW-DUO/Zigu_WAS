package com.zigu.ziguwas.domains.user.repository;

import com.zigu.ziguwas.domains.user.entity.User;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

/**
 * @author 최정
 * @since 2026.03.12
 *
 * User JPA Repository
 */
public interface UserRepository extends JpaRepository<User, Long> {

    /**
     * 이메일 기반 탐색
     *
     * @param email 이메일
     * @return User || null에 대한 예외처리 (orElse 사용필수)
     */
    Optional<User> findByEmail(String email);

    /**
     * 이메일 기반 탐색 + 대학(LAZY)까지 한 번에 — 트랜잭션 없이 대학 이름을 읽어야 하는 로그인용
     */
    @EntityGraph(attributePaths = "univ")
    Optional<User> findWithUnivByEmail(String email);

    /**
     * 해당 이메일을 가진 사용자가 DB에 이미 존재하는지
     *
     * @param email 이메일
     * @return
     */
    boolean existsByEmail(String email);

    /**
     * 해당 닉네임을 가진 사용자가 DB에 이미 존재하는지
     *
     * @param nickname 닉네임
     * @return
     */
    boolean existsByNickname(String nickname);
}

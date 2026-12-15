package com.dothis.fintris.user.repository;

import com.dothis.fintris.user.entity.User;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

public interface UserRepository extends JpaRepository<User, Long> {

    Optional<User> findByEmail(String email);

    boolean existsByIdAndDeletedAtIsNull(Long id);

    @Query("select u.id from User u where u.deletedAt < :cutoff")
    List<Long> findIdsWithdrawnBefore(@Param("cutoff") LocalDateTime cutoff);

    // 인증 전에는 로그인할 수 없으니, 인증 안 됐는데 로그인한 적이 있으면 인증이 생기기 전에 가입한 계정이다
    @Modifying
    @Query(value = """
            UPDATE users SET email_verified = 1
            WHERE email_verified = 0 AND last_login_at IS NOT NULL
            """, nativeQuery = true)
    int backfillEmailVerified();
}

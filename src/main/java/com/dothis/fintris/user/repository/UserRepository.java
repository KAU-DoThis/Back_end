package com.dothis.fintris.user.repository;

import com.dothis.fintris.user.entity.User;
import org.springframework.data.jpa.repository.JpaRepository;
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
}

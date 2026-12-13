package com.dothis.fintris.user.repository;

import com.dothis.fintris.user.entity.Consent;
import com.dothis.fintris.user.entity.ConsentItem;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

// 같은 초에 저장된 행은 createdAt이 같을 수 있어서 최신 순서는 id로 정한다
public interface ConsentRepository extends JpaRepository<Consent, Long> {

    List<Consent> findAllByUser_IdOrderByIdDesc(Long userId);

    Optional<Consent> findFirstByUser_IdAndItemOrderByIdDesc(Long userId, ConsentItem item);

    // 마지막 CODEF 동의가 cutoff 전 철회이고, 지울 금융 데이터(연동·거래·블록·나눌 돈)가 남은 탈퇴 전 사용자
    @Query(value = """
            SELECT c.user_id FROM consents c
            JOIN users u ON u.user_id = c.user_id AND u.deleted_at IS NULL
            WHERE c.consent_id = (SELECT MAX(c2.consent_id) FROM consents c2
                                  WHERE c2.user_id = c.user_id AND c2.item = 'CODEF')
              AND c.agreed = 0
              AND c.created_at < :cutoff
              AND (EXISTS (SELECT 1 FROM linked_accounts la WHERE la.user_id = c.user_id)
                   OR EXISTS (SELECT 1 FROM transactions t WHERE t.user_id = c.user_id)
                   OR EXISTS (SELECT 1 FROM blocks b WHERE b.user_id = c.user_id)
                   OR EXISTS (SELECT 1 FROM waiting_funds w WHERE w.user_id = c.user_id))
            """, nativeQuery = true)
    List<Long> findUserIdsCodefWithdrawnBefore(@Param("cutoff") LocalDateTime cutoff);
}

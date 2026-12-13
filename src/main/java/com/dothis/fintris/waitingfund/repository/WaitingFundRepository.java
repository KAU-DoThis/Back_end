package com.dothis.fintris.waitingfund.repository;

import com.dothis.fintris.waitingfund.entity.WaitingFund;
import com.dothis.fintris.waitingfund.entity.WaitingFundSource;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

public interface WaitingFundRepository extends JpaRepository<WaitingFund, Long> {

    // 홈 "나눌 돈"은 남은 금액이 있는 것만, 먼저 생긴 순서로 보여 준다
    List<WaitingFund> findAllByUser_IdAndAmountGreaterThanOrderByCreatedAtAsc(Long userId, long amount);

    // 입금 거래로 만든 추가 입금 나눌 돈 (#59)
    Optional<WaitingFund> findFirstBySourceTransactionIdAndSource(Long sourceTransactionId, WaitingFundSource source);

    // 불변식 확인용: 블록 잔액 합 + 대기 자금 합 = 실제 잔액
    @Query("select coalesce(sum(w.amount), 0) from WaitingFund w where w.user.id = :userId")
    long sumAmountByUserId(@Param("userId") Long userId);

    // 입금 알림용: 최근에 생긴 출처별 나눌 돈
    List<WaitingFund> findAllByUser_IdAndSourceAndCreatedAtGreaterThanEqual(Long userId, WaitingFundSource source,
                                                                           LocalDateTime since);
}

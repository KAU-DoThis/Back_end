package com.dothis.fintris.contextquestion.repository;

import com.dothis.fintris.contextquestion.entity.ContextQuestion;
import com.dothis.fintris.contextquestion.entity.QuestionStatus;
import com.dothis.fintris.contextquestion.entity.QuestionType;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface ContextQuestionRepository extends JpaRepository<ContextQuestion, Long> {

    boolean existsByTransactionId(Long transactionId);

    // 같은 질문에 답이 동시에 오면 하나씩 처리한다. 뒤의 요청은 이미 닫힌 질문을 보고 거절된다
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select q from ContextQuestion q where q.id = :id")
    Optional<ContextQuestion> findByIdForUpdate(@Param("id") Long id);

    boolean existsByTransaction_Id(Long transactionId);

    // 이 거래들 중 아직 답할 수 있는 질문이 있는 거래 ID (거래 목록의 확인 필요 선택지용)
    @Query("""
            select q.transaction.id from ContextQuestion q
            where q.transaction.id in :transactionIds and q.status in :statuses and q.createdAt > :since
            """)
    List<Long> findAnswerableTransactionIds(@Param("transactionIds") Collection<Long> transactionIds,
                                            @Param("statuses") Collection<QuestionStatus> statuses,
                                            @Param("since") LocalDateTime since);

    // 아직 답할 수 있는(만든 지 30일 안 된) 질문 중 가장 최근 거래의 것
    @EntityGraph(attributePaths = {"transaction"})
    Optional<ContextQuestion> findFirstByUser_IdAndStatusInAndCreatedAtAfterOrderByTransaction_OccurredAtDesc(
            Long userId, Collection<QuestionStatus> statuses, LocalDateTime since);

    // 같은 답을 전에도 했는지 보려고 같은 유형·같은 답의 다른 질문을 가져온다
    @EntityGraph(attributePaths = {"transaction"})
    List<ContextQuestion> findAllByUser_IdAndTypeAndAnswerTagAndIdNot(
            Long userId, QuestionType type, String answerTag, Long id);

    @EntityGraph(attributePaths = {"transaction", "transaction.linkedAccount"})
    List<ContextQuestion> findAllByUser_IdAndStatusInOrderByTransaction_OccurredAtDesc(
            Long userId, Collection<QuestionStatus> statuses);

    @EntityGraph(attributePaths = {"transaction", "transaction.linkedAccount"})
    List<ContextQuestion> findAllByUser_IdAndStatusInAndCreatedAtAfterOrderByTransaction_OccurredAtDesc(
            Long userId, Collection<QuestionStatus> statuses, LocalDateTime since);
}

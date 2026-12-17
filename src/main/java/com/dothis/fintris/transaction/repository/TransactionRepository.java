package com.dothis.fintris.transaction.repository;

import com.dothis.fintris.transaction.entity.Transaction;
import com.dothis.fintris.transaction.entity.TransactionStatus;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Slice;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;

// 목록 조회의 linkedAccountId·blockId·status는 null이면 조건을 걸지 않는다
// extraIds: 블록 필터에 같이 넣을 거래 id. 블록 확정 전 거래는 블록에 반영되지 않아 t.block이 비어 있어서
// 거래 목록에서만 표시용 블록으로 골라 넘긴다 (QA 22행). 빈 IN을 피하려고 없으면 NO_IDS를 넘긴다
public interface TransactionRepository extends JpaRepository<Transaction, Long> {

    List<Long> NO_IDS = List.of(-1L);

    @Query("select t.externalKey from Transaction t where t.user.id = :userId and t.externalKey in :keys")
    List<String> findExistingExternalKeys(@Param("userId") Long userId, @Param("keys") Collection<String> keys);

    // 카드 취소는 같은 키의 기존 거래를 고쳐야 해서 키가 아니라 거래를 가져온다
    List<Transaction> findAllByUser_IdAndExternalKeyIn(Long userId, Collection<String> keys);

    // AI 분류를 아직 안 거친 거래. 계좌 종류를 분류 요청에 넣으므로 같이 읽는다
    @Query("""
            select t from Transaction t left join fetch t.linkedAccount
            where t.user.id = :userId and t.classifiedBy is null
            order by t.occurredAt asc, t.id asc
            """)
    List<Transaction> findUnclassified(@Param("userId") Long userId);

    // 내 계좌 간 이체 짝 찾기용: 기간 안의 취소 안 된 거래 (계좌를 같이 읽는다)
    @Query("""
            select t from Transaction t left join fetch t.linkedAccount
            where t.user.id = :userId and t.occurredAt >= :from and t.occurredAt <= :to and t.isCanceled = false
            """)
    List<Transaction> findAllForTransferMatch(@Param("userId") Long userId,
                                              @Param("from") LocalDateTime from, @Param("to") LocalDateTime to);

    // 체크카드 중복 판정용. 은행·카드 구분이 필요해 계좌를 함께 가져온다
    @EntityGraph(attributePaths = "linkedAccount")
    @Query("""
            select t from Transaction t
            where t.user.id = :userId and t.occurredAt >= :from and t.isCanceled = false
              and t.direction = com.dothis.fintris.transaction.entity.TransactionDirection.OUT
            """)
    List<Transaction> findOutgoingSince(@Param("userId") Long userId, @Param("from") LocalDateTime from);

    // 개발 서버 시연 거래 날짜 옮기기. 블록에 반영되지 않은 거래의 날짜 열만 고친다 (고친 행 수)
    @Modifying
    @Query("update Transaction t set t.occurredAt = :occurredAt where t.id = :id and t.block is null")
    int moveUnreflectedOccurredAt(@Param("id") Long id, @Param("occurredAt") LocalDateTime occurredAt);

    // 블록 제안의 월 평균 수입. sumTotals의 들어온 돈과 같은 기준이다
    // 입금은 모두 소비 제외(excluded)라 excluded로 거르지 않고, 본인 계좌 이동(SELF_TRANSFER)·더치페이 받은 돈만 뺀다
    @Query("""
            select sum(t.amount) from Transaction t left join t.category c
              left join com.dothis.fintris.dutchpay.entity.DutchPayTransaction d on d.transaction = t
            where t.user.id = :userId and t.occurredAt >= :from and t.isCanceled = false
              and t.direction = com.dothis.fintris.transaction.entity.TransactionDirection.IN
              and (c.code is null or c.code <> 'SELF_TRANSFER') and d.id is null
            """)
    Long sumIncomingSince(@Param("userId") Long userId, @Param("from") LocalDateTime from);

    // 블록 반영을 다시 맞출 후보. 취소·소비 제외된 거래도 되돌려야 해서 함께 고른다
    @Query("""
            select t.id from Transaction t
            where t.user.id = :userId and t.occurredAt >= :from
              and t.direction = com.dothis.fintris.transaction.entity.TransactionDirection.OUT
            order by t.occurredAt, t.id
            """)
    List<Long> findOutgoingIdsSince(@Param("userId") Long userId, @Param("from") LocalDateTime from);

    // 추가 입금 나눌 돈을 다시 맞출 후보 (#59). 취소된 입금도 나눌 돈에서 빼야 해서 함께 고른다
    @Query("""
            select t.id from Transaction t
            where t.user.id = :userId and t.occurredAt >= :from
              and t.direction = com.dothis.fintris.transaction.entity.TransactionDirection.IN
            order by t.occurredAt, t.id
            """)
    List<Long> findIncomingIdsSince(@Param("userId") Long userId, @Param("from") LocalDateTime from);

    // 블록 상세: 이 블록에 반영된 최근 거래 (사용형 최근 거래, 고정지출형 납부 기록)
    @EntityGraph(attributePaths = {"linkedAccount", "category", "block"})
    List<Transaction> findTop12ByBlock_IdOrderByOccurredAtDescIdDesc(Long blockId);

    // 고정지출형 블록 기록 "납부 기록 전체 보기"
    @EntityGraph(attributePaths = "linkedAccount")
    Slice<Transaction> findByBlock_IdOrderByOccurredAtDescIdDesc(Long blockId, Pageable pageable);

    // 블록 상태 판정: 고정지출 블록에 이번 달 낸 금액 합. 취소 거래는 블록 연결이 풀리기 전이라도 뺀다
    @Query("""
            select coalesce(sum(t.amount), 0) from Transaction t
            where t.block.id = :blockId and t.occurredAt >= :from and t.isCanceled = false
            """)
    long sumBlockPaidSince(@Param("blockId") Long blockId, @Param("from") LocalDateTime from);

    // 블록 상세 "오늘 쓴 돈"·상태 판정 소진액: 거래 금액 합(spent)과 이 블록에서 실제로 뺀 금액 합(deducted)
    // 더치페이는 블록 잔액을 바꾸지 않아 거래 금액 그대로 센다. 예전 방식으로 이 블록에 돌려놓은 받은 돈만 뺀다
    // 취소 거래는 블록 연결이 풀리기 전(동기화 중)에도 빼서 소진 속도가 잠깐 앞서 나가지 않게 한다
    @Query("""
            select new com.dothis.fintris.transaction.repository.BlockSpent(
              coalesce(sum(t.amount - case when d.block.id = :blockId then coalesce(d.returnedAmount, 0) else 0 end), 0),
              coalesce(sum(t.blockAmount), 0)
                - coalesce(sum(case when d.block.id = :blockId then d.returnedAmount else 0 end), 0))
            from Transaction t
              left join com.dothis.fintris.dutchpay.entity.DutchPayTransaction d on d.transaction = t
            where t.block.id = :blockId and t.occurredAt >= :from and t.occurredAt < :to and t.isCanceled = false
            """)
    BlockSpent sumBlockSpent(@Param("blockId") Long blockId,
                             @Param("from") LocalDateTime from, @Param("to") LocalDateTime to);

    // 블록 상세 소진 속도: 이 블록에 반영된 거래 금액의 날짜별 합. 더치페이도 위와 같이 센다
    @Query("""
            select new com.dothis.fintris.transaction.repository.DayTotal(
              cast(t.occurredAt as LocalDate), coalesce(sum(t.amount - case when d.block.id = :blockId then coalesce(d.returnedAmount, 0) else 0 end), 0))
            from Transaction t
              left join com.dothis.fintris.dutchpay.entity.DutchPayTransaction d on d.transaction = t
            where t.block.id = :blockId and t.occurredAt >= :from and t.occurredAt < :to and t.isCanceled = false
            group by cast(t.occurredAt as LocalDate)
            """)
    List<DayTotal> sumBlockSpentByDay(@Param("blockId") Long blockId,
                                      @Param("from") LocalDateTime from, @Param("to") LocalDateTime to);

    // 블록 상세 소진 속도의 현금 비율. 빠른 입력(MANUAL)으로 적은 지출만 위와 같은 방식으로 더한다
    @Query("""
            select coalesce(sum(t.amount - case when d.block.id = :blockId then coalesce(d.returnedAmount, 0) else 0 end), 0)
            from Transaction t
              left join com.dothis.fintris.dutchpay.entity.DutchPayTransaction d on d.transaction = t
            where t.block.id = :blockId and t.occurredAt >= :from and t.occurredAt < :to and t.isCanceled = false
              and t.source = com.dothis.fintris.transaction.entity.TransactionSource.MANUAL
            """)
    long sumBlockCashSpent(@Param("blockId") Long blockId,
                           @Param("from") LocalDateTime from, @Param("to") LocalDateTime to);

    @EntityGraph(attributePaths = {"linkedAccount", "category", "block"})
    @Query("""
            select t from Transaction t
            where t.user.id = :userId and t.occurredAt >= :from and t.occurredAt < :to
              and (:linkedAccountId is null or t.linkedAccount.id = :linkedAccountId)
              and (:blockId is null or t.block.id = :blockId or t.id in :extraIds)
              and (:status is null or t.status = :status)
              and (:keyword is null or t.merchantOrPayee like concat('%', :keyword, '%') escape '\\')
              and t.checkCardDuplicate = false
            order by t.occurredAt desc, t.id desc
            """)
    Slice<Transaction> findPage(@Param("userId") Long userId,
                                @Param("from") LocalDateTime from, @Param("to") LocalDateTime to,
                                @Param("linkedAccountId") Long linkedAccountId, @Param("blockId") Long blockId,
                                @Param("extraIds") Collection<Long> extraIds,
                                @Param("status") TransactionStatus status, @Param("keyword") String keyword,
                                Pageable pageable);

    // 초불이 채팅에 보내는 거래. 거래 목록과 같은 범위(취소·소비 제외 포함, 체크카드 중복 제외)를 최신순으로, 개수를 정해 가져온다
    @EntityGraph(attributePaths = {"linkedAccount", "category", "block"})
    @Query("""
            select t from Transaction t
            where t.user.id = :userId and t.occurredAt >= :from and t.occurredAt < :to
              and t.checkCardDuplicate = false
            order by t.occurredAt desc, t.id desc
            """)
    List<Transaction> findRecentForCoach(@Param("userId") Long userId, @Param("from") LocalDateTime from,
                                         @Param("to") LocalDateTime to, Pageable pageable);

    // 취소된 거래는 빼고, 소비 제외 거래는 쓴 돈에서만 뺀다
    // v5에서는 입금도 소비 제외라 들어온 돈은 excluded 대신 본인 계좌 이동(SELF_TRANSFER)만 뺀다
    // 본인 계좌 이동 입금은 분류 전엔 카테고리가 없다. 분류 때 isOwnAccountTransfer로 보내 SELF_TRANSFER가 되면 빠진다
    // 더치페이(N-06): 거래 하나하나는 통장 금액 그대로 두고, 합계는 결제의 내 몫만 쓴 돈으로 세고 받은 돈은 들어온 돈에서 뺀다
    @Query("""
            select new com.dothis.fintris.transaction.repository.TransactionTotals(
              coalesce(sum(case when t.direction = com.dothis.fintris.transaction.entity.TransactionDirection.OUT
                                 and t.excluded = false then coalesce(d.myShare, t.amount) else 0 end), 0),
              coalesce(sum(case when t.direction = com.dothis.fintris.transaction.entity.TransactionDirection.IN
                                 and (c.code is null or c.code <> 'SELF_TRANSFER') and d.id is null
                                 then t.amount else 0 end), 0),
              coalesce(sum(case when t.status = com.dothis.fintris.transaction.entity.TransactionStatus.PROVISIONAL
                                 then 1 else 0 end), 0),
              coalesce(sum(case when t.status = com.dothis.fintris.transaction.entity.TransactionStatus.NEEDS_REVIEW
                                 then 1 else 0 end), 0))
            from Transaction t left join t.category c
              left join com.dothis.fintris.dutchpay.entity.DutchPayTransaction d on d.transaction = t
            where t.user.id = :userId and t.occurredAt >= :from and t.occurredAt < :to and t.isCanceled = false
              and (:linkedAccountId is null or t.linkedAccount.id = :linkedAccountId)
              and (:blockId is null or t.block.id = :blockId or t.id in :extraIds)
              and t.checkCardDuplicate = false
            """)
    TransactionTotals sumTotals(@Param("userId") Long userId,
                                @Param("from") LocalDateTime from, @Param("to") LocalDateTime to,
                                @Param("linkedAccountId") Long linkedAccountId, @Param("blockId") Long blockId,
                                @Param("extraIds") Collection<Long> extraIds);

    default TransactionTotals sumTotals(Long userId, LocalDateTime from, LocalDateTime to,
                                        Long linkedAccountId, Long blockId) {
        return sumTotals(userId, from, to, linkedAccountId, blockId, NO_IDS);
    }

    // 소진 속도 경고 상세: 이 블록에 반영된 거래의 카테고리별 합
    @Query("""
            select new com.dothis.fintris.transaction.repository.CategorySpent(
              c.id, c.code, c.name, count(t), coalesce(sum(t.amount), 0))
            from Transaction t left join t.category c
            where t.block.id = :blockId and t.occurredAt >= :from and t.occurredAt < :to
            group by c.id, c.code, c.name
            """)
    List<CategorySpent> sumBlockSpentByCategory(@Param("blockId") Long blockId,
                                                @Param("from") LocalDateTime from, @Param("to") LocalDateTime to);

    // 소비 분석(F-01) 카테고리별 쓴 돈. 거래 목록의 쓴 돈과 같은 조건이라 합이 목록 합계와 맞는다
    // 더치페이 결제는 내 몫만 센다
    @Query("""
            select new com.dothis.fintris.transaction.repository.CategorySpent(
              c.id, c.code, c.name, count(t), coalesce(sum(coalesce(d.myShare, t.amount)), 0))
            from Transaction t left join t.category c
              left join com.dothis.fintris.dutchpay.entity.DutchPayTransaction d on d.transaction = t
            where t.user.id = :userId and t.occurredAt >= :from and t.occurredAt < :to
              and t.direction = com.dothis.fintris.transaction.entity.TransactionDirection.OUT
              and t.isCanceled = false and t.excluded = false
            group by c.id, c.code, c.name
            """)
    List<CategorySpent> sumSpentByCategory(@Param("userId") Long userId,
                                           @Param("from") LocalDateTime from, @Param("to") LocalDateTime to);

    // 소비 분석 시간대별 횟수용. sumSpentByCategory와 같은 조건이다
    @Query("""
            select t.occurredAt from Transaction t
            where t.user.id = :userId and t.category.id = :categoryId
              and t.occurredAt >= :from and t.occurredAt < :to
              and t.direction = com.dothis.fintris.transaction.entity.TransactionDirection.OUT
              and t.isCanceled = false and t.excluded = false
            """)
    List<LocalDateTime> findSpentTimes(@Param("userId") Long userId, @Param("categoryId") Long categoryId,
                                       @Param("from") LocalDateTime from, @Param("to") LocalDateTime to);

    // 소비 분석 반복 지출용. sumSpentByCategory와 같은 조건이다
    @EntityGraph(attributePaths = "category")
    @Query("""
            select t from Transaction t
            where t.user.id = :userId and t.occurredAt >= :from and t.occurredAt < :to
              and t.direction = com.dothis.fintris.transaction.entity.TransactionDirection.OUT
              and t.isCanceled = false and t.excluded = false
            """)
    List<Transaction> findSpent(@Param("userId") Long userId,
                                @Param("from") LocalDateTime from, @Param("to") LocalDateTime to);

    // 날짜별 쓴 돈(출금 합계, 양수). 취소·소비 제외 거래는 빼고 목록과 같은 조건을 건다. 더치페이 결제는 내 몫만 센다
    @Query("""
            select new com.dothis.fintris.transaction.repository.DayTotal(
              cast(t.occurredAt as LocalDate), coalesce(sum(coalesce(d.myShare, t.amount)), 0))
            from Transaction t
              left join com.dothis.fintris.dutchpay.entity.DutchPayTransaction d on d.transaction = t
            where t.user.id = :userId and t.occurredAt >= :from and t.occurredAt < :to
              and t.direction = com.dothis.fintris.transaction.entity.TransactionDirection.OUT
              and t.isCanceled = false and t.excluded = false
              and (:linkedAccountId is null or t.linkedAccount.id = :linkedAccountId)
              and (:blockId is null or t.block.id = :blockId or t.id in :extraIds)
              and (:status is null or t.status = :status)
              and (:keyword is null or t.merchantOrPayee like concat('%', :keyword, '%') escape '\\')
            group by cast(t.occurredAt as LocalDate)
            """)
    List<DayTotal> sumByDay(@Param("userId") Long userId,
                            @Param("from") LocalDateTime from, @Param("to") LocalDateTime to,
                            @Param("linkedAccountId") Long linkedAccountId, @Param("blockId") Long blockId,
                            @Param("extraIds") Collection<Long> extraIds,
                            @Param("status") TransactionStatus status, @Param("keyword") String keyword);

    default List<DayTotal> sumByDay(Long userId, LocalDateTime from, LocalDateTime to,
                                    Long linkedAccountId, Long blockId, TransactionStatus status) {
        return sumByDay(userId, from, to, linkedAccountId, blockId, NO_IDS, status, null);
    }
}

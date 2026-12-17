package com.dothis.fintris.waitingfund.service;

import com.dothis.fintris.dutchpay.repository.DutchPayTransactionRepository;
import com.dothis.fintris.transaction.entity.Transaction;
import com.dothis.fintris.transaction.entity.TransactionDirection;
import com.dothis.fintris.user.entity.User;
import com.dothis.fintris.waitingfund.entity.WaitingFund;
import com.dothis.fintris.waitingfund.entity.WaitingFundSource;
import com.dothis.fintris.waitingfund.repository.WaitingFundRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;

// 거래가 들어오고 나갈 때 나눌 돈을 맞춘다 (#59, 기능명세서 F-21). 블록 잔액 합 + 나눌 돈 합 = 실제 잔액을 지키기 위한 것
// - 블록 확정 뒤 입금은 추가 입금 나눌 돈으로 모은다. 입금이 취소·삭제되면 남은 만큼 뺀다
// - 더치페이에 묶인 입금은 나눌 돈을 늘리거나 줄이지 않는다. 더치페이는 블록·나눌 돈에 영향을 주지 않는다
// - 블록이 0에서 멈춰 덜 뺀 출금은 나눌 돈에서 뺀다 (남은 돈 → 추가 입금 → 정기 입금 → 절약분 순)
// 호출하는 쪽(BlockReflector)의 트랜잭션 안에서 쓴다. 나눌 돈 충돌은 @Version으로 막는다
// TODO: 정기 입금(월급·용돈) 구분과 자동 배분은 입금원 분석이 붙으면 넣는다. 지금은 모두 추가 입금이다
@Component
@RequiredArgsConstructor
public class WaitingFundLedger {

    static final String SELF_TRANSFER_CODE = "SELF_TRANSFER";
    static final String REFUND_DESCRIPTION_SUFFIX = " 결제에서 돌아온 돈";
    private static final ZoneId KST = ZoneId.of("Asia/Seoul");
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("M월 d일");
    // 모자란 금액을 뺄 순서 (이슈 #59)
    private static final Map<WaitingFundSource, Integer> SHORTFALL_ORDER = Map.of(
            WaitingFundSource.OTHER, 0,
            WaitingFundSource.EXTRA_INCOME, 1,
            WaitingFundSource.REGULAR_INCOME, 2,
            WaitingFundSource.SAVING, 3);

    private final WaitingFundRepository waitingFundRepository;
    private final DutchPayTransactionRepository dutchPayTransactionRepository;

    // ---------- 입금 → 추가 입금 ----------

    // 나눌 돈으로 모아야 하는 입금인지: 블록 확정 뒤, 취소 아님, 자기 계좌 간 이동 아님
    public boolean shouldHold(Transaction transaction, LocalDateTime blocksConfirmedAt) {
        return blocksConfirmedAt != null
                && transaction.getDirection() == TransactionDirection.IN
                && !transaction.isCanceled()
                && transaction.getAmount() > 0
                && !transaction.getOccurredAt().isBefore(blocksConfirmedAt)
                && !isSelfTransfer(transaction);
    }

    public boolean needsIncomeReconcile(Transaction transaction, LocalDateTime blocksConfirmedAt) {
        if (transaction.getDirection() != TransactionDirection.IN || linkedToDutchPay(transaction)) {
            return false;
        }
        long held = incomeFund(transaction).map(WaitingFund::getOriginalAmount).orElse(0L);
        return held != target(transaction, blocksConfirmedAt);
    }

    // 지금 거래 상태에 맞게 추가 입금 나눌 돈을 만들거나 늘리고 줄인다. 이미 블록으로 나눈 돈은 되돌리지 않는다
    public void reconcileIncome(Transaction transaction, LocalDateTime blocksConfirmedAt) {
        if (transaction.getDirection() != TransactionDirection.IN || transaction.getId() == null
                || linkedToDutchPay(transaction)) {
            return;
        }
        long target = target(transaction, blocksConfirmedAt);
        Optional<WaitingFund> found = incomeFund(transaction);
        long held = found.map(WaitingFund::getOriginalAmount).orElse(0L);
        if (target == held) {
            return;
        }
        if (found.isEmpty()) {
            waitingFundRepository.save(WaitingFund.builder()
                    .user(transaction.getUser())
                    .source(WaitingFundSource.EXTRA_INCOME)
                    .label(WaitingFundSource.EXTRA_INCOME.getDefaultLabel())
                    .description(incomeDescription(transaction))
                    .amount(target)
                    .originalAmount(target)
                    .sourceTransactionId(transaction.getId())
                    .build());
            return;
        }
        found.get().changeOriginal(target - held, LocalDateTime.now(KST));
    }

    // 이미 블록·나눌 돈에 들어가 있는 입금으로 표시한다 (개발 서버에서 확정일을 앞당긴 기간의 입금)
    // 다 나눈 0원 추가 입금을 남겨 두면, 나중에 다시 맞춰도 같은 입금으로 나눌 돈이 새로 생기지 않는다
    public void markCounted(Transaction transaction, LocalDateTime blocksConfirmedAt) {
        if (!shouldHold(transaction, blocksConfirmedAt) || incomeFund(transaction).isPresent()) {
            return;
        }
        waitingFundRepository.save(WaitingFund.builder()
                .user(transaction.getUser())
                .source(WaitingFundSource.EXTRA_INCOME)
                .label(WaitingFundSource.EXTRA_INCOME.getDefaultLabel())
                .description(incomeDescription(transaction))
                .amount(0)
                .originalAmount(transaction.getAmount())
                .sourceTransactionId(transaction.getId())
                .clearedAt(LocalDateTime.now(KST))
                .build());
    }

    // 더치페이에 묶인 입금은 묶기 전 그대로 둔다 (예전 방식으로 더치페이가 나눈 입금도 다시 모으지 않는다)
    private boolean linkedToDutchPay(Transaction transaction) {
        return dutchPayTransactionRepository.findByTransaction_Id(transaction.getId()).isPresent();
    }

    private long target(Transaction transaction, LocalDateTime blocksConfirmedAt) {
        return shouldHold(transaction, blocksConfirmedAt) ? transaction.getAmount() : 0;
    }

    private Optional<WaitingFund> incomeFund(Transaction transaction) {
        if (transaction.getId() == null) {
            return Optional.empty();
        }
        return waitingFundRepository.findFirstBySourceTransactionIdAndSource(transaction.getId(),
                WaitingFundSource.EXTRA_INCOME);
    }

    // 예: "10월 12일 김*수 입금"
    static String incomeDescription(Transaction transaction) {
        String day = transaction.getOccurredAt().format(DAY);
        String payee = transaction.getMerchantOrPayee();
        return payee == null || payee.isBlank() ? day + " 입금" : day + " " + payee + " 입금";
    }

    private static boolean isSelfTransfer(Transaction transaction) {
        return transaction.getCategory() != null && SELF_TRANSFER_CODE.equals(transaction.getCategory().getCode());
    }

    // ---------- 출금이 블록보다 클 때 ----------

    // 모자란 금액을 나눌 돈에서 순서대로 뺀다. 나눌 돈도 모자라면 뺄 수 있는 만큼만 빼고 뺀 금액을 돌려준다
    // (그래도 남는 금액은 자동으로 줄이지 않고 홈 overAllocated 경고로 보인다, F-21)
    public long takeShortfall(User user, long shortfall) {
        if (shortfall <= 0) {
            return 0;
        }
        List<WaitingFund> funds = waitingFundRepository
                .findAllByUser_IdAndAmountGreaterThanOrderByCreatedAtAsc(user.getId(), 0).stream()
                .sorted(Comparator.comparing((WaitingFund fund) -> SHORTFALL_ORDER.getOrDefault(fund.getSource(), 9)))
                .toList();
        LocalDateTime now = LocalDateTime.now(KST);
        long left = shortfall;
        for (WaitingFund fund : funds) {
            if (left == 0) {
                break;
            }
            long taken = Math.min(fund.getAmount(), left);
            fund.withdraw(taken, now);
            left -= taken;
        }
        return shortfall - left;
    }

    // 출금을 되돌릴 때(취소·카테고리 수정·삭제) 나눌 돈에서 뺐던 금액을 남은 돈으로 돌려준다
    // 뺐던 나눌 돈이 이미 다른 블록으로 나뉘었을 수 있어 원래 나눌 돈이 아니라 새 남은 돈 카드로 돌려준다
    public void refund(Transaction transaction, long amount) {
        if (amount <= 0) {
            return;
        }
        waitingFundRepository.save(WaitingFund.builder()
                .user(transaction.getUser())
                .source(WaitingFundSource.OTHER)
                .label(WaitingFundSource.OTHER.getDefaultLabel())
                .description(transaction.getOccurredAt().format(DAY) + REFUND_DESCRIPTION_SUFFIX)
                .amount(amount)
                .originalAmount(amount)
                .build());
    }
}

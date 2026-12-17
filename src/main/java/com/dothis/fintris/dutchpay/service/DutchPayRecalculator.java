package com.dothis.fintris.dutchpay.service;

import com.dothis.fintris.dutchpay.entity.DutchPay;
import com.dothis.fintris.dutchpay.entity.DutchPayTransaction;
import com.dothis.fintris.dutchpay.repository.DutchPayRepository;
import com.dothis.fintris.dutchpay.repository.DutchPayTransactionRepository;
import com.dothis.fintris.transaction.entity.Transaction;
import com.dothis.fintris.transaction.entity.TransactionDirection;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.Comparator;
import java.util.List;

// 더치페이의 내 몫을 지금 거래 상태에 맞게 다시 맞춘다 (N-06). 내 몫은 쓴 돈·들어온 돈 합계와 소비 분석에만 쓴다
// 블록 잔액과 나눌 돈은 바꾸지 않는다. 예전 방식으로 블록·나눌 돈에 넣어 둔 돈도 건드리지 않는다
// 만들기·수정·해제, 그리고 묶인 거래의 금액이 바뀔 때(카테고리 수정, 취소·부분취소, 삭제) 부른다
@Component
@RequiredArgsConstructor
public class DutchPayRecalculator {

    private final DutchPayRepository dutchPayRepository;
    private final DutchPayTransactionRepository dutchPayTransactionRepository;
    private final DutchPayShareCalculator shareCalculator;

    // 묶인 거래면 그 더치페이 전체를 다시 계산한다
    public void recalculateFor(Transaction transaction) {
        dutchPayTransactionRepository.findByTransaction_Id(transaction.getId())
                .ifPresent(link -> recalculate(dutchPayTransactionRepository.findAllByDutchPay_Id(link.getDutchPay().getId())));
    }

    // 내 몫 합 = 사용자가 정한 값(없으면 결제 합 - 받은 돈)을 결제 금액 비율로 나눈다. 취소된 거래는 0원으로 본다
    public void recalculate(List<DutchPayTransaction> links) {
        DutchPay dutchPay = links.getFirst().getDutchPay();
        // 금액이 같은 결제끼리 남는 1원이 조회 순서에 따라 옮겨 다니지 않게 거래 ID 순으로 둔다
        List<DutchPayTransaction> payments = links.stream().filter(DutchPayRecalculator::isPayment)
                .sorted(Comparator.comparing(link -> link.getTransaction().getId())).toList();
        List<Long> paid = payments.stream().map(link -> effectiveAmount(link.getTransaction())).toList();
        long paidTotal = paid.stream().mapToLong(Long::longValue).sum();
        long receivedTotal = links.stream().filter(link -> !isPayment(link))
                .mapToLong(link -> effectiveAmount(link.getTransaction())).sum();
        long myShareTotal = myShareTotal(dutchPay.getMyShare(), paidTotal, receivedTotal);
        List<Long> shares = shareCalculator.myShares(paid, paidTotal - myShareTotal);
        for (int i = 0; i < payments.size(); i++) {
            DutchPayTransaction link = payments.get(i);
            link.apply(shares.get(i), link.getBlock(), link.getReturnedAmount());
        }
    }

    // 사용자가 정한 내 몫은 0 ~ 결제 합 안으로 맞춘다 (결제가 취소돼 줄어들 수 있다)
    static long myShareTotal(Long chosen, long paidTotal, long receivedTotal) {
        if (chosen == null) {
            return Math.max(0, paidTotal - receivedTotal);
        }
        return Math.clamp(chosen, 0, paidTotal);
    }

    // 해제: 묶음을 지운다
    public void dissolve(DutchPay dutchPay, List<DutchPayTransaction> links) {
        dutchPayTransactionRepository.deleteAll(links);
        dutchPayRepository.delete(dutchPay);
    }

    // 묶음에서 거래를 뺀다. 남은 거래는 호출하는 쪽이 다시 계산한다
    public void remove(List<DutchPayTransaction> links) {
        dutchPayTransactionRepository.deleteAll(links);
    }

    // 거래를 지우기 전에 부른다. 남은 결제가 없으면 더치페이를 해제하고, 있으면 남은 거래로 다시 계산한다
    public void unlink(Transaction transaction) {
        dutchPayTransactionRepository.findByTransaction_Id(transaction.getId()).ifPresent(link -> {
            DutchPay dutchPay = link.getDutchPay();
            List<DutchPayTransaction> links = dutchPayTransactionRepository.findAllByDutchPay_Id(dutchPay.getId());
            List<DutchPayTransaction> rest = links.stream().filter(other -> other != link).toList();
            if (rest.stream().noneMatch(DutchPayRecalculator::isPayment)) {
                dissolve(dutchPay, links);
                return;
            }
            remove(List.of(link));
            recalculate(rest);
        });
    }

    private static boolean isPayment(DutchPayTransaction link) {
        return link.getTransaction().getDirection() == TransactionDirection.OUT;
    }

    private static long effectiveAmount(Transaction transaction) {
        return transaction.isCanceled() ? 0 : transaction.getAmount();
    }
}

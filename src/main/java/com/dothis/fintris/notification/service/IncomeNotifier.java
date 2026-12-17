package com.dothis.fintris.notification.service;

import com.dothis.fintris.notification.entity.NotificationType;
import com.dothis.fintris.notification.repository.NotificationRepository;
import com.dothis.fintris.transaction.entity.Transaction;
import com.dothis.fintris.transaction.repository.TransactionRepository;
import com.dothis.fintris.waitingfund.entity.WaitingFund;
import com.dothis.fintris.waitingfund.entity.WaitingFundSource;
import com.dothis.fintris.waitingfund.repository.WaitingFundRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

// 입금 알림 (v4 9장 EXTRA_INCOME·REGULAR_INCOME). 동기화·분류가 끝난 뒤 돌린다
// 입금으로 새로 생긴 추가 입금·정기 입금 나눌 돈마다 한 번 알림함에 남긴다
// 입금 거래가 AI 분류를 거친 뒤에만 보낸다: 분류 전에는 내 계좌 간 이체도 입금으로 잡혔다가 분류 뒤 빠지기 때문이다
// 정기 입금 나눌 돈은 입금원 분석이 만든다. 만들어지면 여기서 그대로 알린다
@Component
@RequiredArgsConstructor
public class IncomeNotifier {

    static final int LOOKBACK_DAYS = 7; // 분류가 며칠 밀려도 알림을 놓치지 않도록 일주일 안에 생긴 것을 본다
    private static final ZoneId KST = ZoneId.of("Asia/Seoul");

    private final WaitingFundRepository waitingFundRepository;
    private final TransactionRepository transactionRepository;
    private final NotificationRepository notificationRepository;
    private final NotificationService notificationService;

    @Transactional
    public void notifyNew(Long userId) {
        notifyNew(userId, WaitingFundSource.EXTRA_INCOME, NotificationType.EXTRA_INCOME);
        notifyNew(userId, WaitingFundSource.REGULAR_INCOME, NotificationType.REGULAR_INCOME);
    }

    private void notifyNew(Long userId, WaitingFundSource source, NotificationType type) {
        List<WaitingFund> funds = waitingFundRepository.findAllByUser_IdAndSourceAndCreatedAtGreaterThanEqual(
                        userId, source, LocalDateTime.now(KST).minusDays(LOOKBACK_DAYS)).stream()
                // 남은 금액이 0원인 기록(확정일을 앞당겨 이미 들어가 있던 입금)은 알리지 않는다
                .filter(fund -> fund.getSourceTransactionId() != null && fund.getOriginalAmount() > 0
                        && fund.getAmount() > 0)
                .toList();
        if (funds.isEmpty()) {
            return;
        }
        Map<Long, Transaction> transactions = transactionRepository.findAllById(
                        funds.stream().map(WaitingFund::getSourceTransactionId).toList()).stream()
                .collect(Collectors.toMap(Transaction::getId, Function.identity()));
        for (WaitingFund fund : funds) {
            Transaction income = transactions.get(fund.getSourceTransactionId());
            if (income == null || income.getClassifiedBy() == null || alreadyNotified(userId, type, fund)) {
                continue;
            }
            String title = type == NotificationType.REGULAR_INCOME
                    ? "%s %,d원이 들어왔어요".formatted(fund.getLabel(), fund.getOriginalAmount())
                    : "%,d원이 들어왔어요".formatted(fund.getOriginalAmount());
            String body = type == NotificationType.REGULAR_INCOME
                    ? "나눌 돈에 모아뒀어요. 블록에 나눠 넣어 주세요"
                    : "정기 입금이 아니라서 나눌 돈에 따로 모아뒀어요";
            notificationService.notify(fund.getUser(), type, title, body, fund.getId());
        }
    }

    private boolean alreadyNotified(Long userId, NotificationType type, WaitingFund fund) {
        return notificationRepository.existsByUser_IdAndTypeAndRefIdAndCreatedAtGreaterThanEqual(
                userId, type, fund.getId(), fund.getCreatedAt());
    }
}

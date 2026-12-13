package com.dothis.fintris.transaction.client;

import com.dothis.fintris.account.entity.LinkedAccountType;
import com.dothis.fintris.transaction.entity.Transaction;
import com.dothis.fintris.transaction.entity.TransactionDirection;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Set;

// Spring → AI 서버 거래 분류 요청 (docs/BE_AI서버_연동명세.md 2절)
// 잔액·카드번호·계좌번호·송금 메모는 서버 밖으로 내보내지 않는다
// userId: AI 서버가 Job을 사용자 범위로 묶는 값. 상태 조회 URL에도 같이 붙는다
public record ClassifyAiRequest(Long userId, List<Item> transactions) {

    private static final ZoneId KST = ZoneId.of("Asia/Seoul");

    public static ClassifyAiRequest of(Long userId, List<Transaction> transactions) {
        return of(userId, transactions, Set.of());
    }

    public static ClassifyAiRequest of(Long userId, List<Transaction> transactions, Set<Long> ownTransferIds) {
        return new ClassifyAiRequest(userId, transactions.stream()
                .map(transaction -> toItem(transaction, ownTransferIds.contains(transaction.getId()))).toList());
    }

    private static Item toItem(Transaction transaction, boolean ownTransfer) {
        LinkedAccountType accountType = transaction.getLinkedAccount() == null
                ? null : transaction.getLinkedAccount().getType();
        return new Item(
                transaction.getId(),
                // +09:00이 빠지면 AI 서버가 밤 10시 이후 배달 질문을 잘못 판단한다
                transaction.getOccurredAt().atZone(KST).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME),
                transaction.getAmount(),
                transaction.getDirection(),
                transaction.getMerchantOrPayee(),
                transaction.getMerchantType(),
                accountType,
                transaction.isCanceled(),
                ownTransfer);
    }

    public record Item(
            Long transactionId,
            String occurredAt,
            long amount,
            TransactionDirection direction,
            String merchantOrPayee,
            String merchantType,
            LinkedAccountType accountType,
            @JsonProperty("isCanceled") boolean isCanceled,
            @JsonProperty("isOwnAccountTransfer") boolean isOwnAccountTransfer
    ) {
    }
}

package com.dothis.fintris.transaction.service;

import com.dothis.fintris.account.entity.LinkedAccount;
import com.dothis.fintris.account.entity.LinkedAccountType;
import com.dothis.fintris.transaction.entity.Transaction;
import com.dothis.fintris.transaction.entity.TransactionDirection;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class OwnTransferMatcherTest {

    private static final LocalDateTime AT = LocalDateTime.of(2026, 12, 12, 9, 0);

    private static LinkedAccount account(long id) {
        LinkedAccount account = LinkedAccount.builder().institutionCode("0004").type(LinkedAccountType.BANK)
                .connectedId("cid").build();
        ReflectionTestUtils.setField(account, "id", id);
        return account;
    }

    private static Transaction tx(long id, LinkedAccount account, TransactionDirection direction, long amount,
                                  LocalDateTime at) {
        Transaction transaction = Transaction.builder().linkedAccount(account).direction(direction).amount(amount)
                .occurredAt(at).build();
        ReflectionTestUtils.setField(transaction, "id", id);
        return transaction;
    }

    @Test
    @DisplayName("다른 계좌에서 10분 안에 같은 금액이 나가고 들어오면 둘 다 내 계좌 간 이체다")
    void matchesPair() {
        LinkedAccount a = account(1);
        LinkedAccount b = account(2);
        Transaction out = tx(10, a, TransactionDirection.OUT, 300_000, AT);
        Transaction in = tx(11, b, TransactionDirection.IN, 300_000, AT.plusMinutes(1));

        assertThat(OwnTransferMatcher.match(List.of(out, in), List.of(out, in))).containsExactlyInAnyOrder(10L, 11L);
    }

    @Test
    @DisplayName("같은 계좌거나 금액이 다르거나 10분이 넘으면 짝이 아니다")
    void rejects() {
        LinkedAccount a = account(1);
        LinkedAccount b = account(2);
        Transaction out = tx(10, a, TransactionDirection.OUT, 300_000, AT);
        List<Transaction> others = List.of(
                tx(11, a, TransactionDirection.IN, 300_000, AT),
                tx(12, b, TransactionDirection.IN, 299_000, AT),
                tx(13, b, TransactionDirection.IN, 300_000, AT.plusMinutes(11)),
                tx(14, b, TransactionDirection.OUT, 300_000, AT));

        assertThat(OwnTransferMatcher.match(List.of(out), others)).isEmpty();
    }

    @Test
    @DisplayName("짝은 한 번만 쓴다")
    void usesPairOnce() {
        LinkedAccount a = account(1);
        LinkedAccount b = account(2);
        Transaction out1 = tx(10, a, TransactionDirection.OUT, 50_000, AT);
        Transaction out2 = tx(11, a, TransactionDirection.OUT, 50_000, AT);
        Transaction in = tx(12, b, TransactionDirection.IN, 50_000, AT);

        assertThat(OwnTransferMatcher.match(List.of(out1, out2, in), List.of(out1, out2, in)))
                .containsExactlyInAnyOrder(10L, 12L);
    }
}

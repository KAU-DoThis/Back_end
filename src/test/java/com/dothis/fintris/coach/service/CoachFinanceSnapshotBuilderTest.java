package com.dothis.fintris.coach.service;

import com.dothis.fintris.account.entity.LinkedAccount;
import com.dothis.fintris.account.entity.LinkedAccountType;
import com.dothis.fintris.category.entity.Category;
import com.dothis.fintris.category.entity.CategoryType;
import com.dothis.fintris.category.repository.CategoryRepository;
import com.dothis.fintris.coach.client.CoachFinanceSnapshot;
import com.dothis.fintris.dutchpay.entity.DutchPayTransaction;
import com.dothis.fintris.dutchpay.repository.DutchPayTransactionRepository;
import com.dothis.fintris.saving.dto.SavingGoalListResponse;
import com.dothis.fintris.saving.service.SavingGoalService;
import com.dothis.fintris.transaction.entity.Transaction;
import com.dothis.fintris.transaction.entity.TransactionDirection;
import com.dothis.fintris.transaction.entity.TransactionSource;
import com.dothis.fintris.transaction.entity.TransactionStatus;
import com.dothis.fintris.transaction.repository.TransactionRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Pageable;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CoachFinanceSnapshotBuilderTest {

    private static final Long USER_ID = 1L;
    private static final LocalDate TODAY = LocalDate.of(2026, 12, 15);

    @Mock TransactionRepository transactionRepository;
    @Mock DutchPayTransactionRepository dutchPayTransactionRepository;
    @Mock CategoryRepository categoryRepository;
    @Mock SavingGoalService savingGoalService;
    @InjectMocks CoachFinanceSnapshotBuilder builder;

    private final LinkedAccount card = LinkedAccount.builder().institutionCode("0301").type(LinkedAccountType.CARD).build();
    private final Category delivery = Category.builder().id(2L).code("DELIVERY_DINING").name("배달/외식")
            .categoryType(CategoryType.EXPENSE).build();
    private final Category self = Category.builder().id(16L).code("SELF_TRANSFER").name("자기 계좌 간 이동")
            .categoryType(CategoryType.TRANSFER).build();

    @BeforeEach
    void setUp() {
        lenient().when(categoryRepository.findAllByOrderByDisplayOrderAsc()).thenReturn(List.of(delivery, self));
        lenient().when(savingGoalService.getGoals(USER_ID)).thenReturn(new SavingGoalListResponse(List.of()));
    }

    private Transaction transaction(long id, LocalDateTime at, long amount, String merchant, Category category) {
        Transaction transaction = Transaction.builder().linkedAccount(card).occurredAt(at).amount(amount)
                .direction(TransactionDirection.OUT).merchantOrPayee(merchant).source(TransactionSource.CODEF)
                .status(TransactionStatus.CONFIRMED).category(category).build();
        ReflectionTestUtils.setField(transaction, "id", id);
        return transaction;
    }

    @Test
    @DisplayName("3달 전 1일부터 오늘까지 거래·카테고리·절약 목표를 담고, 다 담았으면 complete=true")
    void buildsSnapshot() {
        Transaction pay = transaction(10L, LocalDateTime.of(2026, 12, 3, 12, 0), 24_000, "배민", delivery);
        Transaction move = transaction(11L, LocalDateTime.of(2026, 12, 1, 9, 0), 100_000, "내 계좌", self);
        when(transactionRepository.findRecentForCoach(eq(USER_ID), eq(LocalDateTime.of(2026, 9, 1, 0, 0)),
                eq(LocalDateTime.of(2026, 12, 16, 0, 0)), any(Pageable.class))).thenReturn(List.of(pay, move));
        // 내 몫이 거래 금액보다 큰 잘못된 값은 AI가 요청 전체를 거절하므로 보내지 않는다
        when(dutchPayTransactionRepository.findAllByTransaction_IdIn(any())).thenReturn(List.of(
                DutchPayTransaction.builder().transaction(pay).myShare(12_000L).build(),
                DutchPayTransaction.builder().transaction(move).myShare(200_000L).build()));

        CoachFinanceSnapshot snapshot = builder.build(USER_ID, TODAY);

        assertThat(snapshot.transactionCoverage())
                .isEqualTo(new CoachFinanceSnapshot.Coverage(LocalDate.of(2026, 9, 1), TODAY, true));
        CoachFinanceSnapshot.Transaction first = snapshot.transactions().getFirst();
        assertThat(first.accountType()).isEqualTo("CARD");
        assertThat(first.category()).isEqualTo(new CoachFinanceSnapshot.CategoryRef(2L, "DELIVERY_DINING", "배달/외식"));
        assertThat(first.dutchPay()).isEqualTo(new CoachFinanceSnapshot.DutchPay(12_000L));
        assertThat(first.isOwnAccountTransfer()).isFalse();
        assertThat(snapshot.transactions().get(1).dutchPay()).isNull();
        assertThat(snapshot.transactions().get(1).isOwnAccountTransfer()).isTrue();
        assertThat(snapshot.categories()).extracting(CoachFinanceSnapshot.Category::type)
                .containsExactly("EXPENSE", "TRANSFER");
        assertThat(snapshot.savingGoals()).isEmpty();
    }

    @Test
    @DisplayName("거래가 한도보다 많으면 최신 거래만 보내고 기간 시작을 남은 거래의 가장 이른 날로 당긴다")
    void trimsWhenTooMany() {
        List<Transaction> rows = new ArrayList<>();
        for (int i = 0; i <= CoachFinanceSnapshotBuilder.MAX_TRANSACTIONS; i++) {
            rows.add(transaction(i + 1L, LocalDateTime.of(2026, 12, 15, 9, 0).minusHours(i), 1_000, "편의점", delivery));
        }
        when(transactionRepository.findRecentForCoach(eq(USER_ID), any(), any(), any(Pageable.class))).thenReturn(rows);

        CoachFinanceSnapshot snapshot = builder.build(USER_ID, TODAY);

        assertThat(snapshot.transactions()).hasSize(CoachFinanceSnapshotBuilder.MAX_TRANSACTIONS);
        assertThat(snapshot.transactionCoverage().complete()).isFalse();
        assertThat(snapshot.transactionCoverage().from())
                .isEqualTo(rows.get(CoachFinanceSnapshotBuilder.MAX_TRANSACTIONS - 1).getOccurredAt().toLocalDate());
    }

    @Test
    @DisplayName("가맹점 이름은 제어 문자를 지우고 공백뿐이면 null, 255자를 넘으면 자른다")
    void cleansLabels() {
        assertThat(CoachFinanceSnapshotBuilder.label("  배민\u0000\n")).isEqualTo("배민");
        assertThat(CoachFinanceSnapshotBuilder.label(" \t ")).isNull();
        assertThat(CoachFinanceSnapshotBuilder.label("가".repeat(300))).hasSize(255);
    }
}

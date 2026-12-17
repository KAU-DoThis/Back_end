package com.dothis.fintris.waitingfund.service;

import com.dothis.fintris.category.entity.Category;
import com.dothis.fintris.category.entity.CategoryType;
import com.dothis.fintris.dutchpay.entity.DutchPayTransaction;
import com.dothis.fintris.dutchpay.repository.DutchPayTransactionRepository;
import com.dothis.fintris.transaction.entity.Transaction;
import com.dothis.fintris.transaction.entity.TransactionDirection;
import com.dothis.fintris.transaction.entity.TransactionSource;
import com.dothis.fintris.transaction.entity.TransactionStatus;
import com.dothis.fintris.user.entity.AuthProvider;
import com.dothis.fintris.user.entity.User;
import com.dothis.fintris.user.repository.UserSettingRepository;
import com.dothis.fintris.waitingfund.entity.WaitingFund;
import com.dothis.fintris.waitingfund.entity.WaitingFundSource;
import com.dothis.fintris.waitingfund.repository.WaitingFundRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class WaitingFundLedgerTest {

    private static final LocalDateTime CONFIRMED_AT = LocalDateTime.of(2026, 11, 1, 12, 0);

    @Mock WaitingFundRepository waitingFundRepository;
    @Mock DutchPayTransactionRepository dutchPayTransactionRepository;
    @Mock UserSettingRepository userSettingRepository;
    @InjectMocks WaitingFundLedger ledger;

    private final User user = User.builder().email("user@example.com").authProvider(AuthProvider.EMAIL).build();

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(user, "id", 1L);
        when(dutchPayTransactionRepository.findByTransaction_Id(anyLong())).thenReturn(Optional.empty());
        when(waitingFundRepository.findFirstBySourceTransactionIdAndSource(anyLong(), any()))
                .thenReturn(Optional.empty());
    }

    private Transaction income(long id, LocalDateTime at, long amount) {
        Transaction transaction = Transaction.builder().user(user).occurredAt(at).amount(amount)
                .direction(TransactionDirection.IN).merchantOrPayee("김*수").source(TransactionSource.CODEF)
                .status(TransactionStatus.CONFIRMED).build();
        ReflectionTestUtils.setField(transaction, "id", id);
        return transaction;
    }

    private WaitingFund fund(WaitingFundSource source, long amount) {
        return WaitingFund.builder().user(user).source(source).label(source.getDefaultLabel())
                .amount(amount).originalAmount(amount).build();
    }

    @Test
    @DisplayName("블록 확정 뒤 입금은 추가 입금 나눌 돈으로 모은다")
    void incomeCreatesExtraIncomeFund() {
        Transaction transaction = income(5L, LocalDateTime.of(2026, 11, 12, 9, 0), 120_000);

        assertThat(ledger.needsIncomeReconcile(transaction, CONFIRMED_AT)).isTrue();
        ledger.reconcileIncome(transaction, CONFIRMED_AT);

        ArgumentCaptor<WaitingFund> saved = ArgumentCaptor.forClass(WaitingFund.class);
        verify(waitingFundRepository).save(saved.capture());
        assertThat(saved.getValue().getSource()).isEqualTo(WaitingFundSource.EXTRA_INCOME);
        assertThat(saved.getValue().getLabel()).isEqualTo("추가 입금");
        assertThat(saved.getValue().getDescription()).isEqualTo("11월 12일 김*수 입금");
        assertThat(saved.getValue().getAmount()).isEqualTo(120_000);
        assertThat(saved.getValue().getOriginalAmount()).isEqualTo(120_000);
        assertThat(saved.getValue().getSourceTransactionId()).isEqualTo(5L);
    }

    @Test
    @DisplayName("블록 확정 전 입금, 자기 계좌 간 이동은 모으지 않고, 더치페이에 묶인 입금은 나눌 돈을 바꾸지 않는다")
    void notHeld() {
        Transaction before = income(1L, CONFIRMED_AT.minusDays(1), 50_000);
        Transaction self = income(2L, CONFIRMED_AT.plusDays(1), 50_000);
        self.changeCategoryByUser(Category.builder().code("SELF_TRANSFER").name("자기 계좌 간 이동")
                .categoryType(CategoryType.TRANSFER).displayOrder(16).build());
        Transaction dutch = income(3L, CONFIRMED_AT.plusDays(1), 15_000);
        when(dutchPayTransactionRepository.findByTransaction_Id(3L))
                .thenReturn(Optional.of(DutchPayTransaction.builder().transaction(dutch).build()));

        for (Transaction transaction : List.of(before, self, dutch)) {
            assertThat(ledger.needsIncomeReconcile(transaction, CONFIRMED_AT)).isFalse();
            ledger.reconcileIncome(transaction, CONFIRMED_AT);
        }
        verify(waitingFundRepository, never()).save(any());
    }

    @Test
    @DisplayName("이미 잔액에 들어간 입금으로 표시하면 0원 추가 입금을 남겨, 다시 맞춰도 나눌 돈이 생기지 않는다")
    void markCounted() {
        Transaction transaction = income(5L, CONFIRMED_AT.plusDays(1), 120_000);

        ledger.markCounted(transaction, CONFIRMED_AT);

        ArgumentCaptor<WaitingFund> saved = ArgumentCaptor.forClass(WaitingFund.class);
        verify(waitingFundRepository).save(saved.capture());
        assertThat(saved.getValue().getAmount()).isZero();
        assertThat(saved.getValue().getOriginalAmount()).isEqualTo(120_000);
        when(waitingFundRepository.findFirstBySourceTransactionIdAndSource(5L, WaitingFundSource.EXTRA_INCOME))
                .thenReturn(Optional.of(saved.getValue()));
        assertThat(ledger.needsIncomeReconcile(transaction, CONFIRMED_AT)).isFalse();
    }

    @Test
    @DisplayName("입금이 취소되면 남은 만큼 빼고, 이미 블록으로 나눈 돈은 되돌리지 않는다")
    void canceledIncomeShrinksFund() {
        Transaction transaction = income(5L, CONFIRMED_AT.plusDays(1), 120_000);
        WaitingFund held = fund(WaitingFundSource.EXTRA_INCOME, 120_000);
        held.withdraw(80_000, LocalDateTime.now());
        when(waitingFundRepository.findFirstBySourceTransactionIdAndSource(5L, WaitingFundSource.EXTRA_INCOME))
                .thenReturn(Optional.of(held));

        transaction.cancel();
        ledger.reconcileIncome(transaction, CONFIRMED_AT);

        assertThat(held.getAmount()).isZero();
        assertThat(held.getOriginalAmount()).isZero();
        assertThat(ledger.needsIncomeReconcile(transaction, CONFIRMED_AT)).isFalse();
    }

    @Test
    @DisplayName("모자란 금액은 남은 돈 → 추가 입금 → 정기 입금 → 절약분 순으로 빼고, 뺀 만큼만 돌려준다")
    void shortfallOrder() {
        WaitingFund saving = fund(WaitingFundSource.SAVING, 50_000);
        WaitingFund extra = fund(WaitingFundSource.EXTRA_INCOME, 30_000);
        WaitingFund other = fund(WaitingFundSource.OTHER, 10_000);
        when(waitingFundRepository.findAllByUser_IdAndAmountGreaterThanOrderByCreatedAtAsc(1L, 0))
                .thenReturn(List.of(saving, extra, other));

        assertThat(ledger.takeShortfall(user, 60_000)).isEqualTo(60_000);
        assertThat(other.getAmount()).isZero();
        assertThat(extra.getAmount()).isZero();
        assertThat(saving.getAmount()).isEqualTo(30_000);

        assertThat(ledger.takeShortfall(user, 100_000)).isEqualTo(30_000);
        assertThat(saving.getAmount()).isZero();
    }

    @Test
    @DisplayName("되돌릴 때는 뺐던 금액을 새 남은 돈 카드로 돌려준다")
    void refundCreatesOtherFund() {
        Transaction payment = Transaction.builder().user(user).occurredAt(LocalDateTime.of(2026, 11, 20, 13, 0))
                .amount(50_000).direction(TransactionDirection.OUT).source(TransactionSource.CODEF)
                .status(TransactionStatus.CONFIRMED).build();

        ledger.refund(payment, 20_000);
        ledger.refund(payment, 0);

        ArgumentCaptor<WaitingFund> saved = ArgumentCaptor.forClass(WaitingFund.class);
        verify(waitingFundRepository).save(saved.capture());
        assertThat(saved.getValue().getSource()).isEqualTo(WaitingFundSource.OTHER);
        assertThat(saved.getValue().getAmount()).isEqualTo(20_000);
        assertThat(saved.getValue().getDescription()).isEqualTo("11월 20일 결제에서 돌아온 돈");
    }
}

package com.dothis.fintris.dutchpay.service;

import com.dothis.fintris.block.entity.Block;
import com.dothis.fintris.block.entity.BlockType;
import com.dothis.fintris.dutchpay.entity.DutchPay;
import com.dothis.fintris.dutchpay.entity.DutchPayTransaction;
import com.dothis.fintris.dutchpay.repository.DutchPayRepository;
import com.dothis.fintris.dutchpay.repository.DutchPayTransactionRepository;
import com.dothis.fintris.transaction.entity.Transaction;
import com.dothis.fintris.transaction.entity.TransactionDirection;
import com.dothis.fintris.transaction.entity.TransactionSource;
import com.dothis.fintris.transaction.entity.TransactionStatus;
import com.dothis.fintris.user.entity.AuthProvider;
import com.dothis.fintris.user.entity.User;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DutchPayRecalculatorTest {

    @Mock DutchPayRepository dutchPayRepository;
    @Mock DutchPayTransactionRepository dutchPayTransactionRepository;
    private DutchPayRecalculator recalculator;

    private final User user = User.builder().email("user@example.com").authProvider(AuthProvider.EMAIL).build();
    private final Block living = block(10L, "생활비");
    private final Block travel = block(11L, "여행");
    private final DutchPay dutchPay = DutchPay.builder().user(user).build();

    // 결제 30,000원(생활비)에 15,000원을 받아 생활비에 15,000원을 돌려놓은 상태에서 시작한다
    private Transaction food;
    private Transaction friend;
    private DutchPayTransaction paymentLink;
    private DutchPayTransaction receivedLink;

    @BeforeEach
    void setUp() {
        recalculator = new DutchPayRecalculator(dutchPayRepository, dutchPayTransactionRepository,
                new DutchPayShareCalculator());
        ReflectionTestUtils.setField(dutchPay, "id", 7L);
        food = transaction(1L, 30_000L, TransactionDirection.OUT, living);
        friend = transaction(2L, 15_000L, TransactionDirection.IN, null);
        paymentLink = DutchPayTransaction.builder().dutchPay(dutchPay).transaction(food)
                .myShare(15_000L).block(living).returnedAmount(15_000L).build();
        receivedLink = DutchPayTransaction.builder().dutchPay(dutchPay).transaction(friend).build();
        living.deposit(15_000L);
    }

    private Block block(long id, String name) {
        Block block = Block.builder().user(user).type(BlockType.SPENDING).name(name).balance(100_000L)
                .isDefault(id == 10L).startDate(LocalDate.of(2026, 11, 1)).displayOrder((int) id).build();
        ReflectionTestUtils.setField(block, "id", id);
        return block;
    }

    private Transaction transaction(long id, long amount, TransactionDirection direction, Block block) {
        Transaction transaction = Transaction.builder().user(user).occurredAt(LocalDateTime.of(2026, 11, 15, 19, 0))
                .amount(amount).direction(direction).source(TransactionSource.CODEF)
                .status(TransactionStatus.CONFIRMED).block(block).build();
        ReflectionTestUtils.setField(transaction, "id", id);
        return transaction;
    }

    private void givenLinked(Transaction transaction, DutchPayTransaction link) {
        when(dutchPayTransactionRepository.findByTransaction_Id(transaction.getId())).thenReturn(Optional.of(link));
        when(dutchPayTransactionRepository.findAllByDutchPay_Id(7L)).thenReturn(List.of(paymentLink, receivedLink));
    }

    @Test
    @DisplayName("금액이 같은 결제끼리는 조회 순서가 바뀌어도 남는 1원이 같은 결제에 붙는다")
    void stableOrderForTies() {
        Transaction first = transaction(3L, 10_000L, TransactionDirection.OUT, living);
        Transaction second = transaction(4L, 10_000L, TransactionDirection.OUT, travel);
        DutchPayTransaction firstLink = DutchPayTransaction.builder().dutchPay(dutchPay).transaction(first).build();
        DutchPayTransaction secondLink = DutchPayTransaction.builder().dutchPay(dutchPay).transaction(second).build();
        DutchPayTransaction received = DutchPayTransaction.builder().dutchPay(dutchPay)
                .transaction(transaction(5L, 5_001L, TransactionDirection.IN, null)).build();

        recalculator.recalculate(List.of(firstLink, secondLink, received));
        long firstShare = firstLink.getMyShare();
        recalculator.recalculate(List.of(secondLink, firstLink, received));

        assertThat(firstLink.getMyShare()).isEqualTo(firstShare);
        assertThat(firstLink.getMyShare() + secondLink.getMyShare()).isEqualTo(14_999L);
    }

    @Test
    @DisplayName("결제의 블록이 바뀌어도 내 몫만 다시 계산하고, 블록 잔액과 예전에 돌려놓은 기록은 그대로 둔다")
    void blockMoved() {
        food.reflectTo(travel, 30_000L);
        givenLinked(food, paymentLink);

        recalculator.recalculateFor(food);

        assertThat(living.getBalance()).isEqualTo(115_000L);
        assertThat(travel.getBalance()).isEqualTo(100_000L);
        assertThat(paymentLink.getBlock()).isSameAs(living);
        assertThat(paymentLink.getReturnedAmount()).isEqualTo(15_000L);
        assertThat(paymentLink.getMyShare()).isEqualTo(15_000L);
    }

    @Test
    @DisplayName("부분취소로 결제 금액이 줄면 내 몫만 다시 계산한다")
    void partialCancel() {
        food.changeAmount(20_000L);
        givenLinked(food, paymentLink);

        recalculator.recalculateFor(food);

        assertThat(paymentLink.getMyShare()).isEqualTo(5_000L);
        assertThat(living.getBalance()).isEqualTo(115_000L);
    }

    @Test
    @DisplayName("받은 돈이 줄어든 결제보다 많아지면 내 몫은 0원이다")
    void partialCancelBelowReceived() {
        food.changeAmount(10_000L);
        givenLinked(food, paymentLink);

        recalculator.recalculateFor(food);

        assertThat(paymentLink.getMyShare()).isZero();
    }

    @Test
    @DisplayName("결제가 취소되면 0원으로 보고 내 몫도 0원이다")
    void canceled() {
        food.cancel();
        givenLinked(food, paymentLink);

        recalculator.recalculateFor(food);

        assertThat(paymentLink.getMyShare()).isZero();
        assertThat(living.getBalance()).isEqualTo(115_000L);
    }

    @Test
    @DisplayName("받은 돈 거래를 지우면 묶음에서 빼고 남은 거래로 다시 계산한다")
    void unlinkReceived() {
        givenLinked(friend, receivedLink);

        recalculator.unlink(friend);

        assertThat(paymentLink.getMyShare()).isEqualTo(30_000L);
        assertThat(living.getBalance()).isEqualTo(115_000L);
        verify(dutchPayTransactionRepository).deleteAll(List.of(receivedLink));
    }

    @Test
    @DisplayName("마지막 결제를 지우면 더치페이를 해제하고 블록 잔액은 그대로 둔다")
    void unlinkLastPayment() {
        givenLinked(food, paymentLink);

        recalculator.unlink(food);

        assertThat(living.getBalance()).isEqualTo(115_000L);
        verify(dutchPayRepository).delete(dutchPay);
    }

    @Test
    @DisplayName("받은 돈이 결제보다 많아도 블록 잔액은 바꾸지 않고 내 몫만 정한다")
    void sharesOnly() {
        DutchPay pay = DutchPay.builder().user(user).myShare(30_000L).build();
        DutchPayTransaction dinner = DutchPayTransaction.builder().dutchPay(pay)
                .transaction(transaction(11L, 120_000L, TransactionDirection.OUT, living)).build();
        DutchPayTransaction deposit = DutchPayTransaction.builder().dutchPay(pay)
                .transaction(transaction(12L, 140_000L, TransactionDirection.IN, null)).build();

        recalculator.recalculate(List.of(dinner, deposit));

        assertThat(living.getBalance()).isEqualTo(115_000L);
        assertThat(dinner.getMyShare()).isEqualTo(30_000L);
        assertThat(dinner.getReturnedAmount()).isNull();
    }

    @Test
    @DisplayName("내 몫을 정하지 않으면 결제 합 - 받은 돈, 정했으면 0 ~ 결제 합 안으로 맞춘다")
    void myShareTotal() {
        assertThat(DutchPayRecalculator.myShareTotal(null, 120_000L, 90_000L)).isEqualTo(30_000L);
        assertThat(DutchPayRecalculator.myShareTotal(null, 120_000L, 140_000L)).isZero();
        assertThat(DutchPayRecalculator.myShareTotal(50_000L, 120_000L, 90_000L)).isEqualTo(50_000L);
        assertThat(DutchPayRecalculator.myShareTotal(150_000L, 100_000L, 0L)).isEqualTo(100_000L);
    }
}

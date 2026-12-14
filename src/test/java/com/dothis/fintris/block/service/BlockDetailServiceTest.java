package com.dothis.fintris.block.service;

import com.dothis.fintris.account.entity.LinkedAccount;
import com.dothis.fintris.account.entity.LinkedAccountType;
import com.dothis.fintris.block.dto.BlockDetailResponse;
import com.dothis.fintris.block.dto.BlockHistoryResponse;
import com.dothis.fintris.block.entity.Block;
import com.dothis.fintris.block.entity.BlockRule;
import com.dothis.fintris.block.entity.BlockStatus;
import com.dothis.fintris.block.entity.BlockType;
import com.dothis.fintris.block.repository.BlockCategoryRepository;
import com.dothis.fintris.block.repository.BlockRepository;
import com.dothis.fintris.block.repository.BlockTransferRepository;
import com.dothis.fintris.transaction.entity.Transaction;
import com.dothis.fintris.transaction.entity.TransactionDirection;
import com.dothis.fintris.transaction.entity.TransactionSource;
import com.dothis.fintris.transaction.entity.TransactionStatus;
import com.dothis.fintris.transaction.repository.BlockSpent;
import com.dothis.fintris.transaction.repository.DayTotal;
import com.dothis.fintris.dutchpay.repository.DutchPayTransactionRepository;
import com.dothis.fintris.transaction.repository.TransactionRepository;
import com.dothis.fintris.user.entity.AuthProvider;
import com.dothis.fintris.user.entity.User;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.SliceImpl;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class BlockDetailServiceTest {

    private static final Long USER_ID = 1L;

    @Mock BlockRepository blockRepository;
    @Mock BlockTransferRepository blockTransferRepository;
    @Mock BlockCategoryRepository blockCategoryRepository;
    @Mock TransactionRepository transactionRepository;
    @Mock BlockStatusService blockStatusService;
    @Mock DutchPayTransactionRepository dutchPayTransactionRepository;
    @InjectMocks BlockDetailService service;

    private final User user = User.builder().email("user@example.com").authProvider(AuthProvider.EMAIL).build();
    private final LocalDate today = LocalDate.now(ZoneId.of("Asia/Seoul"));

    {
        ReflectionTestUtils.setField(user, "id", USER_ID);
    }

    private Block given(Block block) {
        ReflectionTestUtils.setField(block, "id", 10L);
        when(blockRepository.findByIdAndDeletedAtIsNull(10L)).thenReturn(Optional.of(block));
        when(blockCategoryRepository.findAllByBlock_Id(10L)).thenReturn(List.of());
        lenient().when(blockStatusService.judge(block)).thenReturn(BlockStatusJudge.Judgement.unknown());
        return block;
    }

    private Transaction reflected(Block block, LocalDateTime at, long amount, String payee) {
        LinkedAccount bank = LinkedAccount.builder().user(user).institutionCode("0004").type(LinkedAccountType.BANK)
                .connectedId("cid-1").accountNumberLast4("1234").build();
        Transaction transaction = Transaction.builder().user(user).linkedAccount(bank).occurredAt(at).amount(amount)
                .direction(TransactionDirection.OUT).merchantOrPayee(payee).source(TransactionSource.CODEF)
                .status(TransactionStatus.CONFIRMED).build();
        transaction.reflectTo(block, amount);
        return transaction;
    }

    @Test
    @DisplayName("사용형: 오늘 쓴 돈과 최근 거래 5건을 채우고, 오늘 가능 금액은 아침 잔액 기준으로 둔다")
    void spendingToday() {
        Block living = given(Block.builder().user(user).type(BlockType.SPENDING).name("생활비").balance(87_700L)
                .isDefault(true).startDate(today.withDayOfMonth(1)).dueDate(today)
                .rule(new BlockRule(1_500_000L, 1, null, null, null, null, null)).displayOrder(1).build());
        when(transactionRepository.sumBlockSpent(eq(10L), any(), any())).thenReturn(new BlockSpent(12_300L, 12_300L));
        List<Transaction> recent = new ArrayList<>();
        for (int i = 0; i < 7; i++) {
            recent.add(reflected(living, today.atTime(9, i), 1_000, "편의점"));
        }
        when(transactionRepository.findTop12ByBlock_IdOrderByOccurredAtDescIdDesc(10L)).thenReturn(recent);

        BlockDetailResponse.SpendingDetail detail =
                (BlockDetailResponse.SpendingDetail) service.getDetail(USER_ID, 10L).detail();

        // 오늘이 기간 마지막 날(남은 1일)이라 아침 잔액 100,000원이 오늘 가능 금액이다
        assertThat(detail.today()).isEqualTo(new BlockDetailResponse.Today(100_000L, 12_300L, 87_700L));
        assertThat(detail.recentTransactions()).hasSize(5);
    }

    @Test
    @DisplayName("사용형: 소진 속도에 쓴 돈 중 직접 적은 현금 비율을 반올림해 넣는다")
    void spendingCashRatio() {
        given(Block.builder().user(user).type(BlockType.SPENDING).name("생활비").balance(87_700L)
                .isDefault(true).startDate(today.withDayOfMonth(1)).dueDate(today)
                .rule(new BlockRule(1_500_000L, 1, null, null, null, null, null)).displayOrder(1).build());
        when(transactionRepository.sumBlockSpent(eq(10L), any(), any())).thenReturn(new BlockSpent(0L, 0L));
        when(transactionRepository.sumBlockSpentByDay(eq(10L), any(), any()))
                .thenReturn(List.of(new DayTotal(today, 30_000L)));
        when(transactionRepository.sumBlockCashSpent(eq(10L), any(), any())).thenReturn(10_000L);

        BlockDetailResponse.SpendingDetail detail =
                (BlockDetailResponse.SpendingDetail) service.getDetail(USER_ID, 10L).detail();

        assertThat(detail.burn().actualSpent()).isEqualTo(30_000L);
        assertThat(detail.burn().cashRatio()).isEqualTo(33);
    }

    @Test
    @DisplayName("주의·위험이면 상태·짧은 이유·이유 문장을 채우고, 사용형은 절약 제안·채우기 버튼을 보여 준다")
    void statusReasonAndActions() {
        Block living = given(Block.builder().user(user).type(BlockType.SPENDING).name("생활비").balance(87_700L)
                .isDefault(true).startDate(today.withDayOfMonth(1)).dueDate(today)
                .rule(new BlockRule(1_500_000L, 1, null, null, null, null, null)).displayOrder(1).build());
        when(blockStatusService.judge(living)).thenReturn(new BlockStatusJudge.Judgement(
                BlockStatus.CAUTION, "소진 빠름", "30일 중 10일이 지났는데 벌써 50%를 썼어요."));
        when(transactionRepository.sumBlockSpent(eq(10L), any(), any())).thenReturn(new BlockSpent(0L, 0L));

        BlockDetailResponse response = service.getDetail(USER_ID, 10L);

        assertThat(response.block().status()).isEqualTo(BlockStatus.CAUTION);
        assertThat(response.block().statusLabel()).isEqualTo("주의");
        assertThat(response.block().statusSubLabel()).isEqualTo("소진 빠름");
        assertThat(response.statusReason()).isEqualTo("30일 중 10일이 지났는데 벌써 50%를 썼어요.");
        assertThat(response.actions()).containsExactly("OPEN_SAVING_SUGGESTIONS", "FILL_FROM_OTHER");
    }

    @Test
    @DisplayName("안전이면 이유 문장과 사용형 버튼이 없다")
    void safeHasNoReason() {
        given(Block.builder().user(user).type(BlockType.SPENDING).name("생활비").balance(87_700L)
                .isDefault(true).startDate(today.withDayOfMonth(1)).dueDate(today)
                .rule(new BlockRule(1_500_000L, 1, null, null, null, null, null)).displayOrder(1).build());
        when(transactionRepository.sumBlockSpent(eq(10L), any(), any())).thenReturn(new BlockSpent(0L, 0L));

        BlockDetailResponse response = service.getDetail(USER_ID, 10L);

        assertThat(response.block().status()).isEqualTo(BlockStatus.SAFE);
        assertThat(response.statusReason()).isNull();
        assertThat(response.actions()).isEmpty();
    }

    @Test
    @DisplayName("고정지출형: 납부 기록과 제때 낸 연속 개월 수를 채운다 (늦게 낸 달에서 멈춘다)")
    void fixedPayments() {
        Block rent = given(Block.builder().user(user).type(BlockType.FIXED).name("월세").balance(600_000L)
                .isDefault(false).startDate(LocalDate.of(2026, 1, 1))
                .rule(new BlockRule(null, null, null, 25, 600_000L, null, null)).displayOrder(2).build());
        when(transactionRepository.findTop12ByBlock_IdOrderByOccurredAtDescIdDesc(10L)).thenReturn(List.of(
                reflected(rent, LocalDateTime.of(2026, 10, 24, 9, 0), 600_000, "김*수"),
                reflected(rent, LocalDateTime.of(2026, 9, 25, 9, 0), 600_000, "김*수"),
                reflected(rent, LocalDateTime.of(2026, 8, 27, 9, 0), 600_000, "김*수"),
                reflected(rent, LocalDateTime.of(2026, 7, 25, 9, 0), 600_000, "김*수")));

        BlockDetailResponse.FixedDetail detail =
                (BlockDetailResponse.FixedDetail) service.getDetail(USER_ID, 10L).detail();

        assertThat(detail.onTimeStreak()).isEqualTo(2);
        assertThat(detail.recentPayments()).hasSize(4);
        assertThat(detail.recentPayments().getFirst()).isEqualTo(new BlockDetailResponse.Payment(
                LocalDate.of(2026, 10, 24), "김*수", "국민은행 ••1234", 600_000L, true));
        assertThat(detail.recentPayments().get(2).onTime()).isFalse();
    }

    @Test
    @DisplayName("고정지출형 부족액은 상태 판정과 같이 이번 달에 낸 금액을 뺀다")
    void fixedShortageAfterPartialPayment() {
        Block rent = given(Block.builder().user(user).type(BlockType.FIXED).name("월세").balance(100_000L)
                .isDefault(false).startDate(LocalDate.of(2026, 1, 1))
                .rule(new BlockRule(null, null, null, 25, 600_000L, null, null)).displayOrder(2).build());
        // 600,000원 중 400,000원 냈고 잔액 100,000원 → 100,000원 부족
        when(blockStatusService.paidThisMonth(eq(rent), any())).thenReturn(400_000L);

        BlockDetailResponse response = service.getDetail(USER_ID, 10L);

        assertThat(((BlockDetailResponse.FixedDetail) response.detail()).shortage()).isEqualTo(100_000);
        assertThat(response.actions()).containsExactly("FILL_FROM_OTHER");

        // 다 냈으면 잔액이 0원이어도 부족 없음, 채우기 버튼도 없음
        when(blockStatusService.paidThisMonth(eq(rent), any())).thenReturn(600_000L);
        BlockDetailResponse paid = service.getDetail(USER_ID, 10L);
        assertThat(((BlockDetailResponse.FixedDetail) paid.detail()).shortage()).isZero();
        assertThat(paid.actions()).isEmpty();
    }

    @Test
    @DisplayName("목표형: 월 확보 금액을 정하지 않았으면 상태 판정과 같은 권장값으로 이번 달 필요 금액을 낸다")
    void goalUsesEffectiveMonthlyTarget() {
        Block travel = given(Block.builder().user(user).type(BlockType.GOAL).name("여행").balance(0L)
                .targetAmount(1_000_000L).isDefault(false).startDate(today.withDayOfMonth(1))
                .dueDate(today.plusMonths(9)).rule(BlockRule.empty()).displayOrder(3).build());
        when(blockStatusService.monthlyTarget(eq(travel), any())).thenReturn(100_000L);
        lenient().when(blockTransferRepository.findHistory(eq(10L), any())).thenReturn(new SliceImpl<>(List.of()));

        BlockDetailResponse.GoalDetail detail =
                (BlockDetailResponse.GoalDetail) service.getDetail(USER_ID, 10L).detail();

        assertThat(detail.thisMonth()).isEqualTo(new BlockDetailResponse.ThisMonth(100_000L, 0, 100_000));
    }

    @Test
    @DisplayName("고정지출형 블록 기록은 반영된 출금을 납부 기록으로 보여 준다")
    void fixedHistory() {
        Block rent = Block.builder().user(user).type(BlockType.FIXED).name("월세").balance(0L).isDefault(false)
                .rule(new BlockRule(null, null, null, 25, 600_000L, null, null)).displayOrder(2).build();
        ReflectionTestUtils.setField(rent, "id", 10L);
        when(blockRepository.findByIdAndDeletedAtIsNull(10L)).thenReturn(Optional.of(rent));
        when(transactionRepository.findByBlock_IdOrderByOccurredAtDescIdDesc(eq(10L), any()))
                .thenReturn(new SliceImpl<>(List.of(reflected(rent, LocalDateTime.of(2026, 10, 25, 9, 0), 600_000, "김*수")),
                        PageRequest.of(0, 20), true));

        BlockHistoryResponse history = service.getHistory(USER_ID, 10L, 0, 20);

        assertThat(history.items()).containsExactly(new BlockHistoryResponse.Item(LocalDate.of(2026, 10, 25),
                BlockHistoryResponse.Kind.PAYMENT, "김*수 납부", "국민은행 ••1234", -600_000L));
        assertThat(history.hasNext()).isTrue();
    }

    @Test
    @DisplayName("납부 기록이 없거나 최근 달이 빠지면 연속 횟수는 0이거나 끊긴다")
    void streakEdges() {
        assertThat(BlockDetailService.onTimeStreak(List.of())).isZero();
        assertThat(BlockDetailService.onTimeStreak(List.of(
                new BlockDetailResponse.Payment(LocalDate.of(2026, 10, 25), "김*수", null, 1, true),
                new BlockDetailResponse.Payment(LocalDate.of(2026, 8, 25), "김*수", null, 1, true)))).isEqualTo(1);
    }
}

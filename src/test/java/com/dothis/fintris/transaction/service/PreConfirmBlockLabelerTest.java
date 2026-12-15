package com.dothis.fintris.transaction.service;

import com.dothis.fintris.block.entity.Block;
import com.dothis.fintris.block.entity.BlockRule;
import com.dothis.fintris.block.entity.BlockRule.AmountMode;
import com.dothis.fintris.block.entity.BlockRule.MatchCondition;
import com.dothis.fintris.block.entity.BlockType;
import com.dothis.fintris.block.repository.BlockCategoryRepository;
import com.dothis.fintris.block.repository.BlockRepository;
import com.dothis.fintris.transaction.entity.Transaction;
import com.dothis.fintris.transaction.entity.TransactionDirection;
import com.dothis.fintris.transaction.entity.TransactionSource;
import com.dothis.fintris.transaction.entity.TransactionStatus;
import com.dothis.fintris.transaction.repository.TransactionRepository;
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
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

// QA 22행: 블록 확정 전 거래에 거래 목록에서만 보여 줄 블록을 고른다
@ExtendWith(MockitoExtension.class)
class PreConfirmBlockLabelerTest {

    private static final Long USER_ID = 1L;
    private static final LocalDateTime NOV_1 = LocalDateTime.of(2026, 11, 1, 0, 0);
    private static final LocalDateTime DEC_1 = LocalDateTime.of(2026, 12, 1, 0, 0);
    private static final LocalDateTime CONFIRMED_AT = LocalDateTime.of(2026, 11, 20, 12, 0);

    @Mock TransactionRepository transactionRepository;
    @Mock BlockRepository blockRepository;
    @Mock BlockCategoryRepository blockCategoryRepository;
    @Mock BlockReflector blockReflector;

    PreConfirmBlockLabeler labeler;
    User user;
    Block living;
    Block rent;

    @BeforeEach
    void setUp() {
        labeler = new PreConfirmBlockLabeler(transactionRepository, blockRepository, blockCategoryRepository,
                blockReflector, new BlockTargetResolver());
        user = User.builder().build();
        ReflectionTestUtils.setField(user, "id", USER_ID);
        living = Block.builder().user(user).type(BlockType.SPENDING).name("생활비").isDefault(true)
                .startDate(LocalDate.of(2026, 11, 1)).displayOrder(1).build();
        ReflectionTestUtils.setField(living, "id", 1L);
        rent = Block.builder().user(user).type(BlockType.FIXED).name("월세")
                .startDate(LocalDate.of(2026, 11, 1)).displayOrder(2)
                .rule(new BlockRule(null, null, null, 5, 500_000L,
                        new MatchCondition("김*수", AmountMode.EXACT, null, null, 3, null), null))
                .build();
        ReflectionTestUtils.setField(rent, "id", 2L);
        lenient().when(blockRepository.findAllByUser_IdAndDeletedAtIsNullOrderByDisplayOrderAsc(USER_ID))
                .thenReturn(List.of(living, rent));
    }

    private Transaction spent(long id, LocalDateTime at, long amount, String payee) {
        Transaction transaction = Transaction.builder().user(user).occurredAt(at).amount(amount)
                .direction(TransactionDirection.OUT).merchantOrPayee(payee)
                .source(TransactionSource.CODEF).status(TransactionStatus.CONFIRMED).build();
        ReflectionTestUtils.setField(transaction, "id", id);
        return transaction;
    }

    @Test
    @DisplayName("확정 전 월세 이체는 월세 블록, 나머지 출금은 생활비 블록으로 붙는다")
    void labelsBeforeConfirmation() {
        when(blockReflector.blocksConfirmedAt(USER_ID)).thenReturn(Optional.of(CONFIRMED_AT));
        Transaction rentPaid = spent(10L, LocalDateTime.of(2026, 11, 5, 9, 0), 500_000, "김민수");
        Transaction coffee = spent(11L, LocalDateTime.of(2026, 11, 7, 9, 0), 4_500, "카페");
        when(transactionRepository.findSpent(USER_ID, NOV_1, CONFIRMED_AT)).thenReturn(List.of(rentPaid, coffee));

        Map<Long, Block> labels = labeler.labels(USER_ID, NOV_1, DEC_1);

        assertThat(labels).containsEntry(10L, rent).containsEntry(11L, living).hasSize(2);
    }

    @Test
    @DisplayName("이미 블록에 반영된 거래는 고르지 않고, 블록을 확정하지 않았으면 아무것도 붙이지 않는다")
    void skipsReflectedAndUnconfirmed() {
        when(blockReflector.blocksConfirmedAt(USER_ID)).thenReturn(Optional.of(CONFIRMED_AT));
        Transaction reflected = spent(12L, LocalDateTime.of(2026, 11, 7, 9, 0), 4_500, "카페");
        reflected.reflectTo(living, 4_500, 0);
        when(transactionRepository.findSpent(USER_ID, NOV_1, CONFIRMED_AT)).thenReturn(List.of(reflected));

        assertThat(labeler.labels(USER_ID, NOV_1, DEC_1)).isEmpty();

        when(blockReflector.blocksConfirmedAt(USER_ID)).thenReturn(Optional.empty());
        assertThat(labeler.labels(USER_ID, NOV_1, DEC_1)).isEmpty();
    }

    @Test
    @DisplayName("확정 뒤의 달을 보면 거래를 읽지 않는다")
    void skipsMonthAfterConfirmation() {
        when(blockReflector.blocksConfirmedAt(USER_ID)).thenReturn(Optional.of(CONFIRMED_AT));

        assertThat(labeler.labels(USER_ID, DEC_1, DEC_1.plusMonths(1))).isEmpty();
        verify(transactionRepository, never()).findSpent(any(), any(), any());
    }
}

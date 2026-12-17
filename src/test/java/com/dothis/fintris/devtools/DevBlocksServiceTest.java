package com.dothis.fintris.devtools;

import com.dothis.fintris.account.entity.LinkedAccount;
import com.dothis.fintris.account.entity.LinkedAccountType;
import com.dothis.fintris.account.repository.LinkedAccountRepository;
import com.dothis.fintris.block.entity.Block;
import com.dothis.fintris.block.entity.BlockType;
import com.dothis.fintris.block.repository.BlockRepository;
import com.dothis.fintris.global.exception.GeneralException;
import com.dothis.fintris.transaction.entity.Transaction;
import com.dothis.fintris.transaction.entity.TransactionDirection;
import com.dothis.fintris.transaction.entity.TransactionSource;
import com.dothis.fintris.transaction.entity.TransactionStatus;
import com.dothis.fintris.transaction.repository.TransactionRepository;
import com.dothis.fintris.transaction.service.BlockReflectionService;
import com.dothis.fintris.user.entity.AuthProvider;
import com.dothis.fintris.user.entity.User;
import com.dothis.fintris.user.entity.UserSetting;
import com.dothis.fintris.user.repository.UserSettingRepository;
import com.dothis.fintris.waitingfund.repository.WaitingFundRepository;
import com.dothis.fintris.waitingfund.service.WaitingFundLedger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DevBlocksServiceTest {

    private static final Long USER_ID = 1L;
    private static final LocalDateTime CONFIRMED = LocalDateTime.of(2026, 11, 10, 15, 0);
    private static final LocalDateTime NOV_1 = LocalDateTime.of(2026, 11, 1, 0, 0);

    @Mock UserSettingRepository userSettingRepository;
    @Mock BlockRepository blockRepository;
    @Mock TransactionRepository transactionRepository;
    @Mock BlockReflectionService blockReflectionService;
    @Mock TransactionTemplate transactionTemplate;
    @Mock LinkedAccountRepository linkedAccountRepository;
    @Mock WaitingFundRepository waitingFundRepository;
    @Mock WaitingFundLedger waitingFundLedger;
    @InjectMocks DevBlocksService service;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void runCallbackInline() {
        lenient().when(transactionTemplate.execute(any()))
                .thenAnswer(invocation -> ((TransactionCallback<Object>) invocation.getArgument(0)).doInTransaction(null));
    }

    private UserSetting confirmedSetting() {
        UserSetting setting = UserSetting.builder().blocksConfirmed(true).build();
        setting.moveBlocksConfirmedAt(CONFIRMED);
        return setting;
    }

    @Test
    @DisplayName("확정 시각을 앞당기면 옮긴 시각부터 출금을 다시 맞추고, 바뀐 것만 센다")
    void moveEarlier() {
        UserSetting setting = confirmedSetting();
        when(userSettingRepository.findByUser_Id(USER_ID)).thenReturn(Optional.of(setting));
        when(transactionRepository.findOutgoingIdsSince(USER_ID, NOV_1)).thenReturn(List.of(10L, 11L, 12L));
        when(blockReflectionService.reconcileIfNeeded(10L, NOV_1)).thenReturn(true);
        when(blockReflectionService.reconcileIfNeeded(11L, NOV_1)).thenReturn(false);
        when(blockReflectionService.reconcileIfNeeded(12L, NOV_1)).thenReturn(true);

        DevBlocksConfirmedAtResponse response = service.moveBlocksConfirmedAt(USER_ID, NOV_1);

        assertThat(setting.getBlocksConfirmedAt()).isEqualTo(NOV_1);
        assertThat(response).isEqualTo(new DevBlocksConfirmedAtResponse(NOV_1, 2, 0, 0));
    }

    private Transaction income(long id, LocalDateTime occurredAt) {
        Transaction transaction = Transaction.builder().occurredAt(occurredAt).amount(50_000L)
                .direction(TransactionDirection.IN).source(TransactionSource.CODEF).status(TransactionStatus.CONFIRMED).build();
        ReflectionTestUtils.setField(transaction, "id", id);
        return transaction;
    }

    @Test
    @DisplayName("앞당긴 기간의 입금은 이미 잔액에 들어간 것으로 표시하고, 실제 잔액과 차이만큼 기본 블록을 맞춘다")
    void moveEarlierFitsBalance() {
        when(userSettingRepository.findByUser_Id(USER_ID)).thenReturn(Optional.of(confirmedSetting()));
        Transaction moved = income(20L, LocalDateTime.of(2026, 11, 5, 9, 0));
        Transaction later = income(21L, LocalDateTime.of(2026, 11, 12, 9, 0));
        when(transactionRepository.findIncomingIdsSince(USER_ID, NOV_1)).thenReturn(List.of(20L, 21L));
        when(transactionRepository.findAllById(List.of(20L, 21L))).thenReturn(List.of(moved, later));
        when(linkedAccountRepository.findAllByUser_IdAndDeletedAtIsNullOrderByCreatedAtAsc(USER_ID)).thenReturn(List.of(
                LinkedAccount.builder().type(LinkedAccountType.BANK).balance(575_678L).build(),
                LinkedAccount.builder().type(LinkedAccountType.CARD).build()));
        when(blockRepository.sumBalanceByUserId(USER_ID)).thenReturn(330_009L);
        when(waitingFundRepository.sumAmountByUserId(USER_ID)).thenReturn(320_858L);
        Block living = Block.builder().type(BlockType.SPENDING).name("생활비").balance(100_000L).isDefault(true)
                .displayOrder(1).build();
        when(blockRepository.findFirstByUser_IdAndIsDefaultTrueAndDeletedAtIsNull(USER_ID)).thenReturn(Optional.of(living));

        DevBlocksConfirmedAtResponse response = service.moveBlocksConfirmedAt(USER_ID, NOV_1);

        verify(waitingFundLedger).markCounted(moved, NOV_1);
        verify(waitingFundLedger, never()).markCounted(later, NOV_1);
        assertThat(response.defaultBlockAdjusted()).isEqualTo(-75_189L);
        assertThat(living.getBalance()).isEqualTo(24_811L);
    }

    @Test
    @DisplayName("블록 충돌이 3번 이어지면 그 거래는 건너뛴다")
    void skipsAfterConflicts() {
        when(userSettingRepository.findByUser_Id(USER_ID)).thenReturn(Optional.of(confirmedSetting()));
        when(transactionRepository.findOutgoingIdsSince(USER_ID, NOV_1)).thenReturn(List.of(10L));
        when(blockReflectionService.reconcileIfNeeded(10L, NOV_1))
                .thenThrow(new OptimisticLockingFailureException("conflict"));

        assertThat(service.moveBlocksConfirmedAt(USER_ID, NOV_1).skipped()).isEqualTo(1);
    }

    @Test
    @DisplayName("블록 확정 전이거나 미래 시각이면 막는다")
    void rejects() {
        when(userSettingRepository.findByUser_Id(USER_ID))
                .thenReturn(Optional.of(UserSetting.builder().blocksConfirmed(false).build()));

        assertThatThrownBy(() -> service.moveBlocksConfirmedAt(USER_ID, NOV_1))
                .isInstanceOf(GeneralException.class)
                .extracting(e -> ((GeneralException) e).getCode())
                .isEqualTo(DevToolsErrorCode.DEV_BLOCKS_NOT_CONFIRMED);
        assertThatThrownBy(() -> service.moveBlocksConfirmedAt(USER_ID, LocalDateTime.now().plusDays(1)))
                .extracting(e -> ((GeneralException) e).getCode())
                .isEqualTo(DevToolsErrorCode.DEV_CONFIRMED_AT_IN_FUTURE);
        verify(transactionRepository, never()).findOutgoingIdsSince(any(), any());
    }

    private Block goalBlock() {
        User user = User.builder().email("user@example.com").authProvider(AuthProvider.EMAIL).build();
        ReflectionTestUtils.setField(user, "id", USER_ID);
        Block block = Block.builder().user(user).type(BlockType.GOAL).name("여행").balance(0L)
                .startDate(LocalDate.of(2026, 12, 1)).dueDate(LocalDate.of(2027, 3, 1)).displayOrder(1).build();
        ReflectionTestUtils.setField(block, "id", 7L);
        return block;
    }

    @Test
    @DisplayName("목표 블록 기한을 과거로 바꾸고, 보내지 않은 시작일은 그대로 둔다")
    void changesGoalDueDateToPast() {
        Block block = goalBlock();
        when(blockRepository.findByIdAndDeletedAtIsNull(7L)).thenReturn(Optional.of(block));

        DevGoalDatesResponse response = service.changeGoalDates(USER_ID, 7L, LocalDate.of(2026, 9, 1),
                LocalDate.of(2026, 12, 10));

        assertThat(response).isEqualTo(new DevGoalDatesResponse(7L, LocalDate.of(2026, 9, 1), LocalDate.of(2026, 12, 10)));
    }

    @Test
    @DisplayName("다른 사람 블록이거나 목표형이 아니면 404, 시작일이 기한보다 늦으면 400")
    void rejectsInvalidGoalDates() {
        Block block = goalBlock();
        when(blockRepository.findByIdAndDeletedAtIsNull(7L)).thenReturn(Optional.of(block));

        assertThatThrownBy(() -> service.changeGoalDates(2L, 7L, null, LocalDate.of(2026, 11, 1)))
                .isInstanceOf(GeneralException.class)
                .extracting("code").isEqualTo(DevToolsErrorCode.DEV_GOAL_BLOCK_NOT_FOUND);
        assertThatThrownBy(() -> service.changeGoalDates(USER_ID, 7L, null, LocalDate.of(2026, 11, 1)))
                .isInstanceOf(GeneralException.class)
                .extracting("code").isEqualTo(DevToolsErrorCode.DEV_GOAL_DATES_INVALID);
        assertThat(block.getDueDate()).isEqualTo(LocalDate.of(2027, 3, 1));
    }
}

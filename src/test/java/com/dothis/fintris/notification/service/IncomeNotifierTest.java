package com.dothis.fintris.notification.service;

import com.dothis.fintris.notification.entity.NotificationType;
import com.dothis.fintris.notification.repository.NotificationRepository;
import com.dothis.fintris.transaction.entity.ClassifiedBy;
import com.dothis.fintris.transaction.entity.Transaction;
import com.dothis.fintris.transaction.repository.TransactionRepository;
import com.dothis.fintris.user.entity.AuthProvider;
import com.dothis.fintris.user.entity.User;
import com.dothis.fintris.waitingfund.entity.WaitingFund;
import com.dothis.fintris.waitingfund.entity.WaitingFundSource;
import com.dothis.fintris.waitingfund.repository.WaitingFundRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class IncomeNotifierTest {

    private static final Long USER_ID = 1L;

    @Mock WaitingFundRepository waitingFundRepository;
    @Mock TransactionRepository transactionRepository;
    @Mock NotificationRepository notificationRepository;
    @Mock NotificationService notificationService;
    @InjectMocks IncomeNotifier notifier;

    private final User user = user();

    private static User user() {
        User user = User.builder().email("user@example.com").authProvider(AuthProvider.EMAIL).build();
        ReflectionTestUtils.setField(user, "id", USER_ID);
        return user;
    }

    private void given(ClassifiedBy classifiedBy) {
        WaitingFund fund = WaitingFund.builder().user(user).source(WaitingFundSource.EXTRA_INCOME).label("추가 입금")
                .amount(120_000L).originalAmount(120_000L).sourceTransactionId(90L).build();
        ReflectionTestUtils.setField(fund, "id", 13L);
        ReflectionTestUtils.setField(fund, "createdAt", LocalDateTime.of(2026, 12, 13, 9, 0));
        Transaction income = Transaction.builder().id(90L).user(user).classifiedBy(classifiedBy).build();
        when(waitingFundRepository.findAllByUser_IdAndSourceAndCreatedAtGreaterThanEqual(eq(USER_ID),
                eq(WaitingFundSource.EXTRA_INCOME), any())).thenReturn(List.of(fund));
        when(waitingFundRepository.findAllByUser_IdAndSourceAndCreatedAtGreaterThanEqual(eq(USER_ID),
                eq(WaitingFundSource.REGULAR_INCOME), any())).thenReturn(List.of());
        when(transactionRepository.findAllById(anyList())).thenReturn(List.of(income));
    }

    @Test
    @DisplayName("분류가 끝난 입금으로 생긴 추가 입금은 알림을 남긴다")
    void notifies() {
        given(ClassifiedBy.AUTO);

        notifier.notifyNew(USER_ID);

        verify(notificationService).notify(user, NotificationType.EXTRA_INCOME, "120,000원이 들어왔어요",
                "정기 입금이 아니라서 나눌 돈에 따로 모아뒀어요", 13L);
    }

    @Test
    @DisplayName("분류 전 입금은 내 계좌 간 이체일 수 있어 기다린다")
    void waitsForClassification() {
        given(null);

        notifier.notifyNew(USER_ID);

        verify(notificationService, never()).notify(any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("이미 보낸 추가 입금은 다시 보내지 않는다")
    void once() {
        given(ClassifiedBy.AUTO);
        when(notificationRepository.existsByUser_IdAndTypeAndRefIdAndCreatedAtGreaterThanEqual(
                eq(USER_ID), eq(NotificationType.EXTRA_INCOME), eq(13L), any())).thenReturn(true);

        notifier.notifyNew(USER_ID);

        verify(notificationService, never()).notify(any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("정기 입금 나눌 돈이 생기면 정기 입금 알림을 남긴다")
    void regularIncome() {
        WaitingFund salary = WaitingFund.builder().user(user).source(WaitingFundSource.REGULAR_INCOME)
                .label("정기 입금 · 월급").amount(2_500_000L).originalAmount(2_500_000L).sourceTransactionId(91L).build();
        ReflectionTestUtils.setField(salary, "id", 14L);
        when(waitingFundRepository.findAllByUser_IdAndSourceAndCreatedAtGreaterThanEqual(eq(USER_ID),
                eq(WaitingFundSource.EXTRA_INCOME), any())).thenReturn(List.of());
        when(waitingFundRepository.findAllByUser_IdAndSourceAndCreatedAtGreaterThanEqual(eq(USER_ID),
                eq(WaitingFundSource.REGULAR_INCOME), any())).thenReturn(List.of(salary));
        when(transactionRepository.findAllById(anyList()))
                .thenReturn(List.of(Transaction.builder().id(91L).user(user).classifiedBy(ClassifiedBy.AUTO).build()));

        notifier.notifyNew(USER_ID);

        verify(notificationService).notify(user, NotificationType.REGULAR_INCOME, "정기 입금 · 월급 2,500,000원이 들어왔어요",
                "나눌 돈에 모아뒀어요. 블록에 나눠 넣어 주세요", 14L);
    }
}

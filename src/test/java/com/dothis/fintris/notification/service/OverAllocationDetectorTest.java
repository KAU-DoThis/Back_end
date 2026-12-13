package com.dothis.fintris.notification.service;

import com.dothis.fintris.account.entity.LinkedAccount;
import com.dothis.fintris.account.entity.LinkedAccountType;
import com.dothis.fintris.account.repository.LinkedAccountRepository;
import com.dothis.fintris.block.repository.BlockRepository;
import com.dothis.fintris.notification.entity.NotificationType;
import com.dothis.fintris.notification.repository.NotificationRepository;
import com.dothis.fintris.user.entity.AuthProvider;
import com.dothis.fintris.user.entity.User;
import com.dothis.fintris.waitingfund.repository.WaitingFundRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OverAllocationDetectorTest {

    private static final Long USER_ID = 1L;

    @Mock LinkedAccountRepository linkedAccountRepository;
    @Mock BlockRepository blockRepository;
    @Mock WaitingFundRepository waitingFundRepository;
    @Mock NotificationRepository notificationRepository;
    @Mock NotificationService notificationService;
    @InjectMocks OverAllocationDetector detector;

    private final User user = user();

    private static User user() {
        User user = User.builder().email("user@example.com").authProvider(AuthProvider.EMAIL).build();
        ReflectionTestUtils.setField(user, "id", USER_ID);
        return user;
    }

    private void given(long bankBalance, long blocks, long waiting) {
        LinkedAccount bank = LinkedAccount.builder().user(user).institutionCode("0004").type(LinkedAccountType.BANK)
                .connectedId("cid").balance(bankBalance).build();
        when(linkedAccountRepository.findAllByUser_IdAndDeletedAtIsNullOrderByCreatedAtAsc(USER_ID)).thenReturn(List.of(bank));
        when(blockRepository.sumBalanceByUserId(USER_ID)).thenReturn(blocks);
        when(waitingFundRepository.sumAmountByUserId(USER_ID)).thenReturn(waiting);
    }

    @Test
    @DisplayName("블록 + 나눌 돈이 실제 잔액보다 크면 넘친 금액으로 알림을 남긴다")
    void notifiesOver() {
        given(1_000_000L, 950_000L, 80_000L);

        detector.detect(USER_ID);

        verify(notificationService).notify(eq(user), eq(NotificationType.OVER_ALLOCATED),
                eq("블록에 나눈 돈이 실제 잔액보다 30,000원 많아요"), any(), eq(null));
    }

    @Test
    @DisplayName("맞거나 7일 안에 이미 보냈으면 보내지 않는다")
    void skips() {
        given(1_000_000L, 950_000L, 50_000L);
        detector.detect(USER_ID);

        given(1_000_000L, 950_000L, 80_000L);
        when(notificationRepository.existsByUser_IdAndTypeAndCreatedAtGreaterThanEqual(eq(USER_ID),
                eq(NotificationType.OVER_ALLOCATED), any())).thenReturn(true);
        detector.detect(USER_ID);

        verify(notificationService, never()).notify(any(), any(), any(), any(), any());
    }
}

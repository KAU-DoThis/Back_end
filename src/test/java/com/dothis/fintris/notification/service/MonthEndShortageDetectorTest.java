package com.dothis.fintris.notification.service;

import com.dothis.fintris.block.entity.Block;
import com.dothis.fintris.block.entity.BlockType;
import com.dothis.fintris.block.repository.BlockRepository;
import com.dothis.fintris.notification.entity.NotificationType;
import com.dothis.fintris.notification.repository.NotificationRepository;
import com.dothis.fintris.notification.repository.NotificationSettingRepository;
import com.dothis.fintris.transaction.repository.DayTotal;
import com.dothis.fintris.transaction.repository.TransactionRepository;
import com.dothis.fintris.user.entity.AuthProvider;
import com.dothis.fintris.user.entity.User;
import com.dothis.fintris.user.entity.UserSetting;
import com.dothis.fintris.user.repository.UserSettingRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Random;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class MonthEndShortageDetectorTest {

    private static final Long USER_ID = 1L;
    private static final LocalDate TODAY = LocalDate.of(2026, 12, 13);

    @Mock BlockRepository blockRepository;
    @Mock TransactionRepository transactionRepository;
    @Mock NotificationRepository notificationRepository;
    @Mock NotificationSettingRepository notificationSettingRepository;
    @Mock UserSettingRepository userSettingRepository;
    @Mock NotificationService notificationService;
    @InjectMocks MonthEndShortageDetector detector;

    private final User user = user();

    private static User user() {
        User user = User.builder().email("user@example.com").authProvider(AuthProvider.EMAIL).build();
        ReflectionTestUtils.setField(user, "id", USER_ID);
        return user;
    }

    private void givenConfirmedAt(LocalDateTime confirmedAt) {
        UserSetting setting = mock(UserSetting.class);
        when(setting.getBlocksConfirmedAt()).thenReturn(confirmedAt);
        when(userSettingRepository.findByUser_Id(USER_ID)).thenReturn(Optional.of(setting));
    }

    // 12월 31일까지 18일 남은 생활비 블록. 지난 28일 매일 dailySpent원씩 썼다
    private Block givenLiving(long balance, long dailySpent) {
        Block living = Block.builder().id(1L).user(user).type(BlockType.SPENDING).name("생활비").balance(balance)
                .startDate(LocalDate.of(2026, 12, 1)).dueDate(LocalDate.of(2026, 12, 31)).build();
        when(blockRepository.findAllByUser_IdAndTypeAndDeletedAtIsNullOrderByDisplayOrderAsc(USER_ID, BlockType.SPENDING))
                .thenReturn(List.of(living));
        List<DayTotal> days = new ArrayList<>();
        for (int i = 1; i <= 28; i++) {
            days.add(new DayTotal(TODAY.minusDays(i), dailySpent));
        }
        when(transactionRepository.sumBlockSpentByDay(eq(1L), any(), any())).thenReturn(days);
        return living;
    }

    @Test
    @DisplayName("이 속도면 기간 끝 전에 모자랄 확률이 30% 이상이면 알림을 남긴다")
    void notifiesWhenLikelyShort() {
        givenConfirmedAt(LocalDateTime.of(2026, 10, 1, 0, 0));
        givenLiving(300_000L, 30_000L); // 18일 × 3만 원 = 54만 원 > 30만 원

        detector.detect(USER_ID, TODAY);

        verify(notificationService).notify(eq(user), eq(NotificationType.MONTH_END_SHORTAGE),
                eq("생활비, 이대로면 기간 끝 전에 모자랄 수 있어요"), eq("지금처럼 쓰면 12월 31일까지 모자랄 가능성이 100%예요"),
                eq(1L));
    }

    @Test
    @DisplayName("잔액이 넉넉하면 보내지 않는다")
    void skipsWhenEnough() {
        givenConfirmedAt(LocalDateTime.of(2026, 10, 1, 0, 0));
        givenLiving(1_000_000L, 30_000L);

        detector.detect(USER_ID, TODAY);

        verify(notificationService, never()).notify(any(), any(), anyString(), anyString(), any());
    }

    @Test
    @DisplayName("블록 확정 뒤 기록이 7일보다 짧으면 예측하지 않는다")
    void skipsShortHistory() {
        givenConfirmedAt(LocalDateTime.of(2026, 12, 9, 10, 0));

        detector.detect(USER_ID, TODAY);

        verify(blockRepository, never()).findAllByUser_IdAndTypeAndDeletedAtIsNullOrderByDisplayOrderAsc(any(), any());
    }

    @Test
    @DisplayName("확률은 남은 날마다 지난 하루 지출을 뽑아 더한 금액이 잔액을 넘는 비율이다")
    void shortagePercent() {
        long[] halfZero = {0, 10_000};

        assertThat(MonthEndShortageDetector.shortagePercent(halfZero, 1, 5_000, new Random(1))).isBetween(45, 55);
        assertThat(MonthEndShortageDetector.shortagePercent(halfZero, 1, 10_000, new Random(1))).isZero();
    }
}

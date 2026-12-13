package com.dothis.fintris.coach.service;

import com.dothis.fintris.notification.entity.Notification;
import com.dothis.fintris.notification.entity.NotificationType;
import com.dothis.fintris.notification.repository.NotificationRepository;
import com.dothis.fintris.transaction.repository.DayTotal;
import com.dothis.fintris.transaction.repository.TransactionRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class IgnoredWarningFinderTest {

    private static final Long USER_ID = 1L;
    private static final Long BLOCK_ID = 10L;
    private static final LocalDate TODAY = LocalDate.now(ZoneId.of("Asia/Seoul"));

    @Mock NotificationRepository notificationRepository;
    @Mock TransactionRepository transactionRepository;
    @InjectMocks IgnoredWarningFinder finder;

    private void warnedDaysAgo(int days) {
        Notification warning = Notification.builder().type(NotificationType.BURN_RATE).title("경고").refId(BLOCK_ID).build();
        ReflectionTestUtils.setField(warning, "createdAt", TODAY.minusDays(days).atTime(9, 0));
        when(notificationRepository.findAllByUser_IdAndTypeAndCreatedAtGreaterThanEqual(eq(USER_ID),
                eq(NotificationType.BURN_RATE), any())).thenReturn(List.of(warning));
    }

    // 경고 전 7일은 하루 beforeDaily, 경고 다음 날부터 어제까지는 하루 afterDaily
    private void spent(int warnedDaysAgo, long beforeDaily, long afterDaily) {
        LocalDate warnedOn = TODAY.minusDays(warnedDaysAgo);
        List<DayTotal> days = new ArrayList<>();
        for (LocalDate date = warnedOn.minusDays(6); date.isBefore(TODAY); date = date.plusDays(1)) {
            days.add(new DayTotal(date, date.isAfter(warnedOn) ? afterDaily : beforeDaily));
        }
        when(transactionRepository.sumBlockSpentByDay(eq(BLOCK_ID), any(), any())).thenReturn(days);
    }

    @Test
    @DisplayName("경고 뒤 하루 평균이 경고 전보다 많으면 무시한 것")
    void spentMoreAfterWarning() {
        warnedDaysAgo(4);
        spent(4, 50_000, 60_000);

        assertThat(finder.ignored(USER_ID, Set.of(BLOCK_ID))).isTrue();
        assertThat(finder.findIgnored(USER_ID, Set.of(BLOCK_ID))).contains(BLOCK_ID);
    }

    @Test
    @DisplayName("경고 뒤에 줄였으면 무시하지 않은 것")
    void spentLessAfterWarning() {
        warnedDaysAgo(4);
        spent(4, 50_000, 30_000);

        assertThat(finder.ignored(USER_ID, Set.of(BLOCK_ID))).isFalse();
    }

    @Test
    @DisplayName("경고 뒤로 3일이 안 지났으면 아직 판단하지 않는다")
    void tooEarly() {
        warnedDaysAgo(3);

        assertThat(finder.ignored(USER_ID, Set.of(BLOCK_ID))).isFalse();
        verify(transactionRepository, never()).sumBlockSpentByDay(any(), any(), any());
    }

    @Test
    @DisplayName("지운 블록의 경고는 보지 않는다")
    void deletedBlock() {
        warnedDaysAgo(4);

        assertThat(finder.ignored(USER_ID, Set.of(99L))).isFalse();
        verify(transactionRepository, never()).sumBlockSpentByDay(any(), any(), any());
    }
}

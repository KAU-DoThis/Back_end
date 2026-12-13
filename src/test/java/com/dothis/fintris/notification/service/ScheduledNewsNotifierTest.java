package com.dothis.fintris.notification.service;

import com.dothis.fintris.home.service.HomeService;
import com.dothis.fintris.notification.entity.NotificationType;
import com.dothis.fintris.notification.repository.NotificationRepository;
import com.dothis.fintris.notification.repository.NotificationSettingRepository;
import com.dothis.fintris.report.dto.MonthlyReportResponse;
import com.dothis.fintris.report.service.MonthlyReportService;
import com.dothis.fintris.user.entity.AuthProvider;
import com.dothis.fintris.user.entity.User;
import com.dothis.fintris.user.repository.UserRepository;
import com.dothis.fintris.user.repository.UserSettingRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ScheduledNewsNotifierTest {

    private static final Long USER_ID = 1L;
    private static final LocalDateTime AT_0810 = LocalDateTime.of(2026, 12, 13, 8, 10);

    @Mock UserSettingRepository userSettingRepository;
    @Mock UserRepository userRepository;
    @Mock NotificationSettingRepository notificationSettingRepository;
    @Mock NotificationRepository notificationRepository;
    @Mock NotificationService notificationService;
    @Mock HomeService homeService;
    @Mock MonthlyReportService monthlyReportService;
    @InjectMocks ScheduledNewsNotifier notifier;

    private final User user = User.builder().email("user@example.com").authProvider(AuthProvider.EMAIL).build();

    @Test
    @DisplayName("가이드 시각(기본 08:00)이 지나면 오늘 쓸 수 있는 돈을 하루 한 번 알린다")
    void dailyGuide() {
        when(notificationSettingRepository.findByUser_Id(USER_ID)).thenReturn(Optional.empty());
        when(homeService.todayRemaining(USER_ID)).thenReturn(40_400L);
        when(userRepository.getReferenceById(USER_ID)).thenReturn(user);

        notifier.dailyGuide(USER_ID, AT_0810);

        verify(notificationService).notify(user, NotificationType.DAILY_GUIDE, "오늘 쓸 수 있는 돈은 40,400원이에요",
                "기본 블록에 남은 돈을 남은 날로 나눈 금액이에요", null);
    }

    @Test
    @DisplayName("가이드 시각 전이거나 오늘 이미 보냈으면 보내지 않는다")
    void dailyGuideSkips() {
        when(notificationSettingRepository.findByUser_Id(USER_ID)).thenReturn(Optional.empty());
        notifier.dailyGuide(USER_ID, AT_0810.withHour(7));

        when(notificationRepository.existsByUser_IdAndTypeAndCreatedAtGreaterThanEqual(eq(USER_ID),
                eq(NotificationType.DAILY_GUIDE), any())).thenReturn(true);
        notifier.dailyGuide(USER_ID, AT_0810);

        verifyNoInteractions(homeService);
        verify(notificationService, never()).notify(any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("지난달 리포트가 있으면 리포트 알림을 한 번 남기고, 없으면 남기지 않는다")
    void monthlyReport() {
        YearMonth november = YearMonth.of(2026, 11);
        when(monthlyReportService.getMonthly(USER_ID, november)).thenReturn(mock(MonthlyReportResponse.class));
        when(userRepository.getReferenceById(USER_ID)).thenReturn(user);

        notifier.monthlyReport(USER_ID, november);

        verify(notificationService).notify(user, NotificationType.REPORT, "11월 리포트가 나왔어요",
                "지난달 소비와 블록 결과를 확인해 보세요", null);
    }

    @Test
    @DisplayName("리포트가 없으면(가입 전 달) 알리지 않는다")
    void noReport() {
        when(monthlyReportService.getMonthly(USER_ID, YearMonth.of(2026, 11))).thenReturn(null);

        notifier.monthlyReport(USER_ID, YearMonth.of(2026, 11));

        verify(notificationService, never()).notify(any(), any(), any(), any(), any());
    }
}

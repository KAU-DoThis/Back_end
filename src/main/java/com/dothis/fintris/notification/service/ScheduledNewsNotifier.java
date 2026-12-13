package com.dothis.fintris.notification.service;

import com.dothis.fintris.home.service.HomeService;
import com.dothis.fintris.notification.entity.NotificationSetting;
import com.dothis.fintris.notification.entity.NotificationType;
import com.dothis.fintris.notification.repository.NotificationRepository;
import com.dothis.fintris.notification.repository.NotificationSettingRepository;
import com.dothis.fintris.report.service.MonthlyReportService;
import com.dothis.fintris.user.repository.UserRepository;
import com.dothis.fintris.user.repository.UserSettingRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.YearMonth;
import java.time.ZoneId;

// 정해진 시각에 보내는 소식 알림 (v4 9장)
// - 일별 가이드(DAILY_GUIDE): 알림 설정의 dailyGuideTime(기본 08:00)이 지나면 하루 한 번 "오늘 쓸 수 있는 돈"
// - 월간 리포트(REPORT): 매월 1일 09시에 지난달 리포트가 있으면 한 번
// 사용자 하나가 실패해도 나머지는 계속한다. 알림을 남기는 트랜잭션은 NotificationService.notify가 연다
@Slf4j
@Component
@RequiredArgsConstructor
public class ScheduledNewsNotifier {

    static final int GUIDE_LATE_LIMIT_HOURS = 2; // 서버가 멈췄다 늦게 돌면 2시간 지난 가이드는 보내지 않는다
    private static final ZoneId KST = ZoneId.of("Asia/Seoul");

    private final UserSettingRepository userSettingRepository;
    private final UserRepository userRepository;
    private final NotificationSettingRepository notificationSettingRepository;
    private final NotificationRepository notificationRepository;
    private final NotificationService notificationService;
    private final HomeService homeService;
    private final MonthlyReportService monthlyReportService;

    @Scheduled(cron = "0 */10 * * * *", zone = "Asia/Seoul")
    public void sendDailyGuides() {
        LocalDateTime now = LocalDateTime.now(KST);
        for (Long userId : userSettingRepository.findActiveConfirmedUserIds()) {
            try {
                dailyGuide(userId, now);
            } catch (RuntimeException e) {
                log.warn("일별 가이드 알림 실패: userId={}, cause={}", userId, e.getClass().getSimpleName());
            }
        }
    }

    void dailyGuide(Long userId, LocalDateTime now) {
        LocalTime guideTime = notificationSettingRepository.findByUser_Id(userId)
                .map(NotificationSetting::getDailyGuideTime).orElse(LocalTime.of(8, 0));
        LocalDateTime guideAt = now.toLocalDate().atTime(guideTime);
        if (now.isBefore(guideAt) || now.isAfter(guideAt.plusHours(GUIDE_LATE_LIMIT_HOURS))
                || notificationRepository.existsByUser_IdAndTypeAndCreatedAtGreaterThanEqual(
                userId, NotificationType.DAILY_GUIDE, now.toLocalDate().atStartOfDay())) {
            return;
        }
        Long todayRemaining = homeService.todayRemaining(userId);
        if (todayRemaining == null) {
            return;
        }
        notificationService.notify(userRepository.getReferenceById(userId), NotificationType.DAILY_GUIDE,
                "오늘 쓸 수 있는 돈은 %,d원이에요".formatted(Math.max(0, todayRemaining)),
                "기본 블록에 남은 돈을 남은 날로 나눈 금액이에요", null);
    }

    @Scheduled(cron = "0 0 9 1 * *", zone = "Asia/Seoul")
    public void sendMonthlyReports() {
        YearMonth lastMonth = YearMonth.from(LocalDate.now(KST)).minusMonths(1);
        for (Long userId : userSettingRepository.findActiveConfirmedUserIds()) {
            try {
                monthlyReport(userId, lastMonth);
            } catch (RuntimeException e) {
                log.warn("월간 리포트 알림 실패: userId={}, cause={}", userId, e.getClass().getSimpleName());
            }
        }
    }

    void monthlyReport(Long userId, YearMonth month) {
        if (notificationRepository.existsByUser_IdAndTypeAndCreatedAtGreaterThanEqual(
                userId, NotificationType.REPORT, month.plusMonths(1).atDay(1).atStartOfDay())
                || monthlyReportService.getMonthly(userId, month) == null) {
            return;
        }
        notificationService.notify(userRepository.getReferenceById(userId), NotificationType.REPORT,
                "%d월 리포트가 나왔어요".formatted(month.getMonthValue()),
                "지난달 소비와 블록 결과를 확인해 보세요", null);
    }
}

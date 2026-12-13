package com.dothis.fintris.coach.service;

import com.dothis.fintris.notification.entity.Notification;
import com.dothis.fintris.notification.entity.NotificationType;
import com.dothis.fintris.notification.repository.NotificationRepository;
import com.dothis.fintris.transaction.repository.DayTotal;
import com.dothis.fintris.transaction.repository.TransactionRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

// 초불이 분노 조건: 소진 속도 경고를 받은 블록이 경고 뒤에 오히려 더 빨리 줄면 경고를 무시한 것으로 본다
// 경고 뒤 하루 평균(경고 다음 날~어제) > 경고 전 하루 평균(경고 날 포함 7일). 경고 뒤로 3일 이상 지나야 비교한다
@Component
@RequiredArgsConstructor
public class IgnoredWarningFinder {

    static final int WATCH_DAYS = 7;     // 이 기간 안에 받은 경고만 본다
    static final int MIN_DAYS_AFTER = 3; // 경고 뒤 이만큼 지나야 판단한다
    static final int BEFORE_DAYS = 7;
    private static final ZoneId KST = ZoneId.of("Asia/Seoul");

    private final NotificationRepository notificationRepository;
    private final TransactionRepository transactionRepository;

    // blockIds: 지금 남아 있는 블록. 지운 블록의 경고는 보지 않는다
    public boolean ignored(Long userId, Collection<Long> blockIds) {
        return findIgnored(userId, blockIds).isPresent();
    }

    // 경고를 무시한 블록. 여러 개면 경고를 가장 최근에 받은 블록
    public Optional<Long> findIgnored(Long userId, Collection<Long> blockIds) {
        LocalDate today = LocalDate.now(KST);
        List<Notification> warnings = notificationRepository.findAllByUser_IdAndTypeAndCreatedAtGreaterThanEqual(
                userId, NotificationType.BURN_RATE, today.minusDays(WATCH_DAYS).atStartOfDay());
        // 블록마다 가장 최근 경고만 본다
        Map<Long, LocalDate> latestWarning = warnings.stream()
                .filter(warning -> warning.getRefId() != null && blockIds.contains(warning.getRefId()))
                .collect(Collectors.toMap(Notification::getRefId, warning -> warning.getCreatedAt().toLocalDate(),
                        (a, b) -> a.isAfter(b) ? a : b));
        return latestWarning.entrySet().stream()
                .sorted(Map.Entry.<Long, LocalDate>comparingByValue().reversed())
                .filter(entry -> spentMoreAfter(entry.getKey(), entry.getValue(), today))
                .map(Map.Entry::getKey)
                .findFirst();
    }

    private boolean spentMoreAfter(Long blockId, LocalDate warnedOn, LocalDate today) {
        long daysAfter = ChronoUnit.DAYS.between(warnedOn, today) - 1;
        if (daysAfter < MIN_DAYS_AFTER) {
            return false;
        }
        LocalDate beforeFrom = warnedOn.minusDays(BEFORE_DAYS - 1);
        List<DayTotal> days = transactionRepository.sumBlockSpentByDay(blockId,
                beforeFrom.atStartOfDay(), today.atStartOfDay());
        long before = sum(days, beforeFrom, warnedOn);
        long after = sum(days, warnedOn.plusDays(1), today.minusDays(1));
        // 하루 평균 비교를 나눗셈 없이: after / daysAfter > before / BEFORE_DAYS
        return after * BEFORE_DAYS > before * daysAfter;
    }

    private static long sum(List<DayTotal> days, LocalDate from, LocalDate to) {
        return days.stream()
                .filter(day -> !day.date().isBefore(from) && !day.date().isAfter(to))
                .mapToLong(day -> day.total() == null ? 0 : day.total())
                .sum();
    }
}

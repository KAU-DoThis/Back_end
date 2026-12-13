package com.dothis.fintris.notification.service;

import com.dothis.fintris.block.entity.Block;
import com.dothis.fintris.block.entity.BlockType;
import com.dothis.fintris.block.repository.BlockRepository;
import com.dothis.fintris.notification.entity.NotificationSetting;
import com.dothis.fintris.notification.entity.NotificationType;
import com.dothis.fintris.notification.repository.NotificationRepository;
import com.dothis.fintris.notification.repository.NotificationSettingRepository;
import com.dothis.fintris.transaction.repository.DayTotal;
import com.dothis.fintris.transaction.repository.TransactionRepository;
import com.dothis.fintris.user.entity.UserSetting;
import com.dothis.fintris.user.repository.UserSettingRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.Map;
import java.util.Random;

// 월말 부족 예측 (F-09). 동기화가 끝날 때마다 돌린다
// 사용형 블록의 지난 하루 지출(최근 28일, 블록 확정 뒤)에서 남은 날 수만큼 뽑아 더하기를 1,000번 해서
// 기간 끝까지 쓸 돈이 지금 잔액보다 클 확률이 30% 이상이면 알림함에 남긴다. 같은 블록은 블록 기간마다 한 번만
// 소진 속도 경고와 같은 알림 설정(burnRate)을 따른다
@Component
@RequiredArgsConstructor
public class MonthEndShortageDetector {

    static final int HISTORY_DAYS = 28;
    static final int MIN_HISTORY_DAYS = 7; // 지난 기록이 7일보다 짧으면 예측하지 않는다
    static final int SAMPLES = 1_000;
    static final int ALERT_PERCENT = 30;
    private static final ZoneId KST = ZoneId.of("Asia/Seoul");

    private final BlockRepository blockRepository;
    private final TransactionRepository transactionRepository;
    private final NotificationRepository notificationRepository;
    private final NotificationSettingRepository notificationSettingRepository;
    private final UserSettingRepository userSettingRepository;
    private final NotificationService notificationService;

    @Transactional
    public void detect(Long userId) {
        detect(userId, LocalDate.now(KST));
    }

    void detect(Long userId, LocalDate today) {
        boolean enabled = notificationSettingRepository.findByUser_Id(userId)
                .map(NotificationSetting::isBurnRateEnabled)
                .orElse(true);
        LocalDateTime confirmedAt = userSettingRepository.findByUser_Id(userId)
                .map(UserSetting::getBlocksConfirmedAt).orElse(null);
        if (!enabled || confirmedAt == null) {
            return;
        }
        // 블록 확정 전 거래는 블록에 반영되지 않아 0원으로 보이므로 그 뒤 날짜만 쓴다
        LocalDate historyFrom = later(today.minusDays(HISTORY_DAYS), confirmedAt.toLocalDate().plusDays(1));
        int historyDays = (int) ChronoUnit.DAYS.between(historyFrom, today);
        if (historyDays < MIN_HISTORY_DAYS) {
            return;
        }
        for (Block block : blockRepository.findAllByUser_IdAndTypeAndDeletedAtIsNullOrderByDisplayOrderAsc(
                userId, BlockType.SPENDING)) {
            check(userId, block, today, historyFrom, historyDays);
        }
    }

    private void check(Long userId, Block block, LocalDate today, LocalDate historyFrom, int historyDays) {
        if (block.getStartDate() == null || block.getDueDate() == null || block.getDueDate().isBefore(today)) {
            return;
        }
        int remainingDays = (int) ChronoUnit.DAYS.between(today, block.getDueDate()); // 내일부터 마지막 날까지
        if (remainingDays <= 0 || alreadyNotified(userId, block)) {
            return;
        }
        long[] daily = dailyHistory(block, historyFrom, today, historyDays);
        int percent = shortagePercent(daily, remainingDays, block.getBalance(), new Random(seed(block, today)));
        if (percent < ALERT_PERCENT) {
            return;
        }
        notificationService.notify(block.getUser(), NotificationType.MONTH_END_SHORTAGE,
                "%s, 이대로면 기간 끝 전에 모자랄 수 있어요".formatted(block.getName()),
                "지금처럼 쓰면 %d월 %d일까지 모자랄 가능성이 %d%%예요"
                        .formatted(block.getDueDate().getMonthValue(), block.getDueDate().getDayOfMonth(), percent),
                block.getId());
    }

    // 지출 없는 날은 0원으로 채운다
    private long[] dailyHistory(Block block, LocalDate from, LocalDate today, int days) {
        Map<LocalDate, Long> byDate = new HashMap<>();
        for (DayTotal day : transactionRepository.sumBlockSpentByDay(block.getId(), from.atStartOfDay(),
                today.atStartOfDay())) {
            byDate.put(day.date(), day.total() == null ? 0 : day.total());
        }
        long[] daily = new long[days];
        for (int i = 0; i < days; i++) {
            daily[i] = byDate.getOrDefault(from.plusDays(i), 0L);
        }
        return daily;
    }

    // 남은 날마다 지난 하루 지출 하나를 뽑아 더한 금액이 잔액보다 큰 비율(%)
    static int shortagePercent(long[] daily, int remainingDays, long balance, Random random) {
        int shortCount = 0;
        for (int sample = 0; sample < SAMPLES; sample++) {
            long spent = 0;
            for (int day = 0; day < remainingDays && spent <= balance; day++) {
                spent += daily[random.nextInt(daily.length)];
            }
            if (spent > balance) {
                shortCount++;
            }
        }
        return Math.round(shortCount * 100f / SAMPLES);
    }

    // 같은 날 다시 돌려도 같은 결과가 나오게 블록·날짜로 시드를 정한다
    private static long seed(Block block, LocalDate today) {
        return block.getId() * 31 + today.toEpochDay();
    }

    private boolean alreadyNotified(Long userId, Block block) {
        return notificationRepository.existsByUser_IdAndTypeAndRefIdAndCreatedAtGreaterThanEqual(
                userId, NotificationType.MONTH_END_SHORTAGE, block.getId(), block.getStartDate().atStartOfDay());
    }

    private static LocalDate later(LocalDate a, LocalDate b) {
        return a.isAfter(b) ? a : b;
    }
}

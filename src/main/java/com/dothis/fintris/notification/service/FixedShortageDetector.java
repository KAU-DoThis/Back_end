package com.dothis.fintris.notification.service;

import com.dothis.fintris.block.entity.Block;
import com.dothis.fintris.block.entity.BlockRule;
import com.dothis.fintris.block.entity.BlockStatus;
import com.dothis.fintris.block.entity.BlockType;
import com.dothis.fintris.block.repository.BlockRepository;
import com.dothis.fintris.block.service.BlockCalculator;
import com.dothis.fintris.block.service.BlockStatusJudge;
import com.dothis.fintris.block.service.BlockStatusService;
import com.dothis.fintris.notification.entity.NotificationSetting;
import com.dothis.fintris.notification.entity.NotificationType;
import com.dothis.fintris.notification.repository.NotificationRepository;
import com.dothis.fintris.notification.repository.NotificationSettingRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;

// 고정지출 납부 부족 감지 (F-09, 긴급). 동기화가 끝날 때마다 돌린다
// 조건은 블록 상태 판정과 같다: 납부일 3일 전 이내에 블록 잔액 + 나눌 돈으로도 납부액을 못 채우면 위험
// 같은 블록은 납부일마다 한 번만 보낸다. 긴급이라 받지 않는 시간·하루 건수와 관계없이 푸시된다 (PushPolicy)
@Component
@RequiredArgsConstructor
public class FixedShortageDetector {

    static final int NOTICE_DAYS = 3; // 납부 3일 전부터 (블록 상태 판정의 위험 기준과 같다)
    private static final ZoneId KST = ZoneId.of("Asia/Seoul");

    private final BlockRepository blockRepository;
    private final BlockStatusService blockStatusService;
    private final NotificationRepository notificationRepository;
    private final NotificationSettingRepository notificationSettingRepository;
    private final NotificationService notificationService;

    @Transactional
    public void detect(Long userId) {
        boolean enabled = notificationSettingRepository.findByUser_Id(userId)
                .map(NotificationSetting::isFixedShortageEnabled)
                .orElse(true);
        if (!enabled) {
            return;
        }
        LocalDate today = LocalDate.now(KST);
        for (Block block : blockRepository.findAllByUser_IdAndTypeAndDeletedAtIsNullOrderByDisplayOrderAsc(
                userId, BlockType.FIXED)) {
            check(userId, block, today);
        }
    }

    private void check(Long userId, Block block, LocalDate today) {
        BlockRule rule = block.getRule();
        if (rule == null || rule.payDay() == null || rule.payAmount() == null || !alertOn(rule)) {
            return;
        }
        LocalDate payDate = BlockCalculator.nextPayDate(today, rule.payDay());
        BlockStatusJudge.Judgement judgement = blockStatusService.judge(block);
        if (judgement.status() != BlockStatus.DANGER || alreadyNotified(userId, block, payDate)) {
            return;
        }
        long shortage = rule.payAmount() - Math.max(0, blockStatusService.paidThisMonth(block, today)) - block.getBalance();
        notificationService.notify(block.getUser(), NotificationType.FIXED_SHORTAGE,
                title(block.getName(), ChronoUnit.DAYS.between(today, payDate), shortage), judgement.reason(), block.getId());
    }

    // 블록의 "납부 3일 전까지 모자라면 알림"을 끄면 보내지 않는다. 정하지 않았으면 켜진 것으로 본다
    private static boolean alertOn(BlockRule rule) {
        return rule.alerts() == null || !Boolean.FALSE.equals(rule.alerts().shortageBefore3Days());
    }

    private boolean alreadyNotified(Long userId, Block block, LocalDate payDate) {
        return notificationRepository.existsByUser_IdAndTypeAndRefIdAndCreatedAtGreaterThanEqual(
                userId, NotificationType.FIXED_SHORTAGE, block.getId(), payDate.minusDays(NOTICE_DAYS).atStartOfDay());
    }

    // 예: "월세 납부까지 2일, 42,000원이 모자라요" / 납부일 당일이면 "오늘 월세 납부일인데 ..."
    static String title(String blockName, long daysLeft, long shortage) {
        String amount = "%,d원이 모자라요".formatted(shortage);
        return daysLeft <= 0
                ? "오늘 %s 납부일인데 %s".formatted(blockName, amount)
                : "%s 납부까지 %d일, %s".formatted(blockName, daysLeft, amount);
    }
}

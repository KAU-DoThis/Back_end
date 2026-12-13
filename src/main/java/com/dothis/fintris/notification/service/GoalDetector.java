package com.dothis.fintris.notification.service;

import com.dothis.fintris.block.entity.Block;
import com.dothis.fintris.block.entity.BlockStatus;
import com.dothis.fintris.block.entity.BlockType;
import com.dothis.fintris.block.repository.BlockRepository;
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
import java.time.LocalDateTime;
import java.time.ZoneId;

// 목표형 블록 알림 감지 (F-09). 동기화가 끝날 때마다 돌린다
// - 확보 미달(GOAL_BEHIND): 20일부터, 블록 상태가 위험이면(월말 예상 확보율 70% 미만 등) 달마다 한 번
// - 기한 지남(GOAL_EXPIRED): 목표일이 지났는데 다 못 모았으면 블록마다 한 번
// - 목표 달성(GOAL_ACHIEVED): 블록 이동·나눌 돈 배분으로 목표 금액을 채우면 블록마다 한 번 (checkAchieved)
@Component
@RequiredArgsConstructor
public class GoalDetector {

    static final int BEHIND_FROM_DAY = 20; // 기능명세서 F-09 "매월 20일 기준"
    private static final ZoneId KST = ZoneId.of("Asia/Seoul");

    private final BlockRepository blockRepository;
    private final BlockStatusService blockStatusService;
    private final NotificationRepository notificationRepository;
    private final NotificationSettingRepository notificationSettingRepository;
    private final NotificationService notificationService;

    @Transactional
    public void detect(Long userId) {
        detect(userId, LocalDate.now(KST));
    }

    void detect(Long userId, LocalDate today) {
        boolean behindEnabled = notificationSettingRepository.findByUser_Id(userId)
                .map(NotificationSetting::isGoalBehindEnabled)
                .orElse(true);
        for (Block block : blockRepository.findAllByUser_IdAndTypeAndDeletedAtIsNullOrderByDisplayOrderAsc(
                userId, BlockType.GOAL)) {
            if (block.getTargetAmount() == null || block.getBalance() >= block.getTargetAmount()) {
                continue;
            }
            if (block.getDueDate() != null && block.getDueDate().isBefore(today)) {
                expired(userId, block);
            } else if (behindEnabled && today.getDayOfMonth() >= BEHIND_FROM_DAY) {
                behind(userId, block, today);
            }
        }
    }

    // 블록에 돈을 넣은 쪽(블록 이동·나눌 돈 배분)이 같은 트랜잭션 안에서 부른다
    public void checkAchieved(Block block) {
        if (block.getType() != BlockType.GOAL || block.getTargetAmount() == null || block.getTargetAmount() <= 0
                || block.getBalance() < block.getTargetAmount()
                || notifiedSince(block.getUser().getId(), NotificationType.GOAL_ACHIEVED, block,
                block.getCreatedAt() == null ? LocalDateTime.MIN : block.getCreatedAt())) {
            return;
        }
        notificationService.notify(block.getUser(), NotificationType.GOAL_ACHIEVED,
                "%s 목표 %,d원을 다 모았어요".formatted(block.getName(), block.getTargetAmount()),
                "목표형 블록에서 쓰거나, 새 목표를 정할 수 있어요", block.getId());
    }

    private void behind(Long userId, Block block, LocalDate today) {
        BlockStatusJudge.Judgement judgement = blockStatusService.judge(block);
        if (judgement.status() != BlockStatus.DANGER
                || notifiedSince(userId, NotificationType.GOAL_BEHIND, block, today.withDayOfMonth(1).atStartOfDay())) {
            return;
        }
        notificationService.notify(block.getUser(), NotificationType.GOAL_BEHIND,
                "%s, 이번 달 모으기가 늦어지고 있어요".formatted(block.getName()), judgement.reason(), block.getId());
    }

    private void expired(Long userId, Block block) {
        if (notifiedSince(userId, NotificationType.GOAL_EXPIRED, block, block.getDueDate().plusDays(1).atStartOfDay())) {
            return;
        }
        notificationService.notify(block.getUser(), NotificationType.GOAL_EXPIRED,
                "%s 목표일이 지났어요".formatted(block.getName()),
                "%,d원 중 %,d원 모았어요. 기한을 늘리거나 모은 만큼으로 끝낼 수 있어요."
                        .formatted(block.getTargetAmount(), block.getBalance()),
                block.getId());
    }

    private boolean notifiedSince(Long userId, NotificationType type, Block block, LocalDateTime since) {
        return notificationRepository.existsByUser_IdAndTypeAndRefIdAndCreatedAtGreaterThanEqual(
                userId, type, block.getId(), since);
    }
}

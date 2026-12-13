package com.dothis.fintris.notification.service;

import com.dothis.fintris.block.entity.Block;
import com.dothis.fintris.block.repository.BlockRepository;
import com.dothis.fintris.block.service.BlockStatusJudge;
import com.dothis.fintris.block.service.BlockStatusService;
import com.dothis.fintris.contextquestion.entity.ContextQuestion;
import com.dothis.fintris.contextquestion.repository.ContextQuestionRepository;
import com.dothis.fintris.global.exception.GeneralException;
import com.dothis.fintris.notification.code.NotificationErrorCode;
import com.dothis.fintris.notification.dto.NotificationBlock;
import com.dothis.fintris.notification.dto.NotificationListResponse;
import com.dothis.fintris.notification.dto.NotificationListResponse.Group;
import com.dothis.fintris.notification.dto.NotificationListResponse.Item;
import com.dothis.fintris.notification.entity.Notification;
import com.dothis.fintris.notification.entity.NotificationCategory;
import com.dothis.fintris.notification.entity.NotificationType;
import com.dothis.fintris.notification.entity.NotificationType.RefTarget;
import com.dothis.fintris.notification.repository.NotificationRepository;
import com.dothis.fintris.user.entity.User;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Slice;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

// 알림함 (v4 9장, F-22)
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class NotificationService {

    static final int RETENTION_DAYS = 30;
    private static final ZoneId KST = ZoneId.of("Asia/Seoul");

    private final NotificationRepository notificationRepository;
    private final BlockRepository blockRepository;
    private final BlockStatusService blockStatusService;
    private final ContextQuestionRepository contextQuestionRepository;
    private final ApplicationEventPublisher eventPublisher;

    // 다른 기능이 알림을 남길 때 부른다. 알림함에 쌓고, 푸시는 저장이 확정된 뒤 PushDispatcher가 보낸다
    @Transactional
    public Notification notify(User user, NotificationType type, String title, String body, Long refId) {
        Notification notification = notificationRepository.save(Notification.builder()
                .user(user).type(type).title(title).body(body).refId(refId).build());
        eventPublisher.publishEvent(new NotificationCreated(notification.getId()));
        return notification;
    }

    public record NotificationCreated(Long notificationId) {
    }

    public NotificationListResponse getNotifications(Long userId, NotificationCategory category, int page, int size) {
        Slice<Notification> slice = notificationRepository.findByUser_IdAndTypeInOrderByCreatedAtDescIdDesc(
                userId, typesOf(category), PageRequest.of(page, size));

        // ALL은 분류별 합계라 홈의 unreadNotificationCount와 같다
        Map<NotificationCategory, Long> counts = new EnumMap<>(NotificationCategory.class);
        for (NotificationCategory each : NotificationCategory.values()) {
            counts.put(each, 0L);
        }
        notificationRepository.findUnreadTypes(userId).forEach(type -> {
            counts.merge(type.getCategory(), 1L, Long::sum);
            counts.merge(NotificationCategory.ALL, 1L, Long::sum);
        });

        Map<Long, NotificationBlock> blocks = blocksOf(userId, slice.getContent());
        Map<Long, LocalDateTime> questionExpiry = questionExpiryOf(userId, slice.getContent());
        LocalDate today = LocalDate.now(KST);
        Map<String, List<Item>> grouped = new LinkedHashMap<>();
        for (Notification notification : slice.getContent()) {
            NotificationBlock block = notification.getType().getRefTarget() == RefTarget.BLOCK
                    && notification.getRefId() != null ? blocks.get(notification.getRefId()) : null;
            LocalDateTime expiresAt = notification.getType().getRefTarget() == RefTarget.QUESTION
                    && notification.getRefId() != null ? questionExpiry.get(notification.getRefId()) : null;
            grouped.computeIfAbsent(groupLabel(notification.getCreatedAt().toLocalDate(), today), label -> new ArrayList<>())
                    .add(Item.from(notification, block, expiresAt));
        }
        List<Group> groups = grouped.entrySet().stream().map(entry -> new Group(entry.getKey(), entry.getValue())).toList();
        return new NotificationListResponse(counts, groups, RETENTION_DAYS, slice.hasNext());
    }

    // 이 페이지의 블록 알림이 가리키는 블록을 한 번에 읽는다. 지워졌거나 남의 블록이면 뺀다
    private Map<Long, NotificationBlock> blocksOf(Long userId, List<Notification> notifications) {
        Set<Long> blockIds = refIdsOf(notifications, RefTarget.BLOCK);
        if (blockIds.isEmpty()) {
            return Map.of();
        }
        List<Block> blocks = blockRepository.findAllById(blockIds).stream()
                .filter(block -> block.getDeletedAt() == null && block.isOwnedBy(userId))
                .toList();
        Map<Long, BlockStatusJudge.Judgement> statuses = blockStatusService.judgeAll(blocks);
        return blocks.stream().collect(Collectors.toMap(Block::getId,
                block -> NotificationBlock.of(block, statuses.get(block.getId()))));
    }

    private Map<Long, LocalDateTime> questionExpiryOf(Long userId, List<Notification> notifications) {
        Set<Long> questionIds = refIdsOf(notifications, RefTarget.QUESTION);
        if (questionIds.isEmpty()) {
            return Map.of();
        }
        return contextQuestionRepository.findAllById(questionIds).stream()
                .filter(question -> question.isOwnedBy(userId) && question.expiresAt() != null)
                .collect(Collectors.toMap(ContextQuestion::getId, ContextQuestion::expiresAt));
    }

    private static Set<Long> refIdsOf(List<Notification> notifications, RefTarget target) {
        return notifications.stream()
                .filter(notification -> notification.getType().getRefTarget() == target)
                .map(Notification::getRefId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
    }

    @Transactional
    public void markRead(Long userId, Long notificationId) {
        Notification notification = notificationRepository.findById(notificationId)
                .orElseThrow(() -> GeneralException.of(NotificationErrorCode.NOTIFICATION_NOT_FOUND));
        if (!notification.isOwnedBy(userId)) {
            throw GeneralException.of(NotificationErrorCode.NOTIFICATION_FORBIDDEN);
        }
        notification.markRead(LocalDateTime.now(KST));
    }

    public long countUnread(Long userId) {
        return notificationRepository.countByUser_IdAndReadAtIsNull(userId);
    }

    private List<NotificationType> typesOf(NotificationCategory category) {
        return Arrays.stream(NotificationType.values())
                .filter(type -> category == NotificationCategory.ALL || type.getCategory() == category)
                .toList();
    }

    // 이번 주는 월요일부터 어제까지
    static String groupLabel(LocalDate date, LocalDate today) {
        if (date.equals(today)) {
            return "오늘";
        }
        LocalDate monday = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        return date.isBefore(monday) ? "이전" : "이번 주";
    }
}

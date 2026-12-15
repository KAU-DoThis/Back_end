package com.dothis.fintris.notification.service;

import com.dothis.fintris.block.entity.Block;
import com.dothis.fintris.block.entity.BlockRule;
import com.dothis.fintris.block.entity.BlockType;
import com.dothis.fintris.block.repository.BlockRepository;
import com.dothis.fintris.block.service.BlockCalculator;
import com.dothis.fintris.block.service.BlockStatusJudge;
import com.dothis.fintris.block.service.BlockStatusService;
import com.dothis.fintris.global.exception.GeneralException;
import com.dothis.fintris.notification.code.NotificationDetailErrorCode;
import com.dothis.fintris.notification.code.NotificationErrorCode;
import com.dothis.fintris.notification.dto.BurnRateDetailResponse;
import com.dothis.fintris.notification.dto.BurnRateDetailResponse.DayAmount;
import com.dothis.fintris.notification.dto.BurnRateDetailResponse.TopIncrease;
import com.dothis.fintris.notification.dto.FixedShortageDetailResponse;
import com.dothis.fintris.notification.dto.NotificationBlock;
import com.dothis.fintris.notification.dto.NotificationDetailResponse;
import com.dothis.fintris.notification.entity.Notification;
import com.dothis.fintris.notification.entity.NotificationType;
import com.dothis.fintris.notification.repository.NotificationRepository;
import com.dothis.fintris.saving.dto.SavingSuggestionListResponse;
import com.dothis.fintris.saving.entity.SuggestionStatus;
import com.dothis.fintris.saving.service.SavingSuggestionService;
import com.dothis.fintris.transaction.repository.CategorySpent;
import com.dothis.fintris.transaction.repository.TransactionRepository;
import com.dothis.fintris.waitingfund.repository.WaitingFundRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Collectors;

// 이상 징후 상세 (v4 9장 13-1). 볼 때마다 지금 잔액·거래로 다시 계산한다(calculatedAt)
// 상세가 있는 알림: BURN_RATE(소진 속도), FIXED_SHORTAGE(고정지출 납부 부족). 그 밖은 블록 상세로 보낸다
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class NotificationDetailService {

    private static final ZoneId KST = ZoneId.of("Asia/Seoul");
    private static final String FILL_FROM_OTHER = "FILL_FROM_OTHER";
    private static final String CREATE_SAVING_GOAL = "CREATE_SAVING_GOAL";
    private static final String ALLOCATE_WAITING_FUND = "ALLOCATE_WAITING_FUND";

    private final NotificationRepository notificationRepository;
    private final BlockRepository blockRepository;
    private final TransactionRepository transactionRepository;
    private final BlockStatusService blockStatusService;
    private final SavingSuggestionService savingSuggestionService;
    private final WaitingFundRepository waitingFundRepository;

    // 절약 후보를 다시 계산해 저장하므로 읽기 전용이 아니다
    @Transactional
    public NotificationDetailResponse getDetail(Long userId, Long notificationId) {
        Notification notification = notificationRepository.findById(notificationId)
                .orElseThrow(() -> GeneralException.of(NotificationErrorCode.NOTIFICATION_NOT_FOUND));
        if (!notification.isOwnedBy(userId)) {
            throw GeneralException.of(NotificationErrorCode.NOTIFICATION_FORBIDDEN);
        }
        NotificationType type = notification.getType();
        if ((type != NotificationType.BURN_RATE && type != NotificationType.FIXED_SHORTAGE)
                || notification.getRefId() == null) {
            throw GeneralException.of(NotificationDetailErrorCode.NOTIFICATION_NO_DETAIL);
        }
        Block block = blockRepository.findByIdAndDeletedAtIsNull(notification.getRefId())
                .filter(found -> found.isOwnedBy(userId))
                .orElseThrow(() -> GeneralException.of(NotificationDetailErrorCode.NOTIFICATION_BLOCK_GONE));
        LocalDate today = LocalDate.now(KST);
        return type == NotificationType.FIXED_SHORTAGE
                ? fixedShortage(notification, block, today)
                : burnRate(notification, block, today);
    }

    // 고정지출 납부 부족: 지금 모자란 금액과 옮기기 제안. 자동으로 옮기지 않고 /blocks/simulate로 확인받는다
    private FixedShortageDetailResponse fixedShortage(Notification notification, Block block, LocalDate today) {
        BlockRule rule = block.getRule();
        Integer payDay = rule == null ? null : rule.payDay();
        long payAmount = rule == null || rule.payAmount() == null ? 0 : rule.payAmount();
        if (payDay == null || payAmount <= 0) {
            throw GeneralException.of(NotificationDetailErrorCode.NOTIFICATION_NO_DETAIL);
        }
        LocalDate payDate = BlockCalculator.nextPayDate(today, payDay);
        long paid = Math.max(0, blockStatusService.paidThisMonth(block, today));
        long shortage = Math.max(0, payAmount - paid - block.getBalance());
        long waitingTotal = waitingFundRepository.sumAmountByUserId(block.getUser().getId());

        BlockStatusJudge.Judgement judgement = blockStatusService.judge(block);
        NotificationBlock summary = NotificationBlock.of(block, judgement);
        FixedShortageDetailResponse.SuggestedTransfer suggestion = shortage == 0 ? null
                : suggestTransfer(block, shortage);
        List<String> actions = new ArrayList<>();
        if (suggestion != null) {
            actions.add(FILL_FROM_OTHER);
        }
        if (shortage > 0 && waitingTotal > 0) {
            actions.add(ALLOCATE_WAITING_FUND);
        }
        NotificationType type = notification.getType();
        return new FixedShortageDetailResponse(
                notification.getId(), type, type.isUrgent(),
                new FixedShortageDetailResponse.Block(block.getId(), block.getName(), block.getBalance(),
                        summary.color(), summary.status(), summary.fillRate()),
                payDate, ChronoUnit.DAYS.between(today, payDate), payAmount, paid, shortage, waitingTotal,
                judgement.reason(), suggestion, List.copyOf(actions), LocalDateTime.now(KST));
    }

    // 사용형 블록 중 잔액이 가장 많은 블록, 없으면 목표형에서 모자란 만큼(그 블록 잔액까지만) 옮기자고 한다
    private FixedShortageDetailResponse.SuggestedTransfer suggestTransfer(Block target, long shortage) {
        List<Block> others = blockRepository.findAllByUser_IdAndDeletedAtIsNullOrderByDisplayOrderAsc(
                        target.getUser().getId()).stream()
                .filter(other -> !other.getId().equals(target.getId()) && other.getBalance() > 0)
                .toList();
        return pickSource(others, BlockType.SPENDING)
                .or(() -> pickSource(others, BlockType.GOAL))
                .map(from -> new FixedShortageDetailResponse.SuggestedTransfer(from.getId(), from.getName(),
                        target.getId(), Math.min(shortage, from.getBalance())))
                .orElse(null);
    }

    private static Optional<Block> pickSource(List<Block> blocks, BlockType type) {
        return blocks.stream().filter(block -> block.getType() == type)
                .max(Comparator.comparingLong(Block::getBalance));
    }

    // 절약 후보는 조회할 때 다시 계산해 ID를 정하므로 절약 탭을 아직 안 열었어도 후보가 생긴다
    private Long savingSuggestionId(Long userId, List<TopIncrease> topIncreases) {
        if (topIncreases.isEmpty()) {
            return null;
        }
        // 관심 없음으로 둔 후보는 다시 권하지 않는다
        Map<Long, Long> suggestionByCategory = savingSuggestionService.getSuggestions(userId).suggestions().stream()
                .filter(item -> item.status() == SuggestionStatus.PENDING)
                .collect(Collectors.toMap(item -> item.category().categoryId(), SavingSuggestionListResponse.Item::suggestionId));
        return topIncreases.stream()
                .map(increase -> suggestionByCategory.get(increase.categoryId()))
                .filter(Objects::nonNull)
                .findFirst()
                .orElse(null);
    }

    private BurnRateDetailResponse.Block detailBlock(Block block, long remainingDays) {
        NotificationBlock summary = NotificationBlock.of(block, blockStatusService.judge(block));
        return new BurnRateDetailResponse.Block(block.getId(), block.getName(), block.getBalance(), remainingDays,
                summary.color(), summary.status(), summary.fillRate());
    }

    private BurnRateDetailResponse burnRate(Notification notification, Block block, LocalDate today) {
        LocalDateTime recentFrom = today.minusDays(BurnRateCalculator.RECENT_DAYS - 1).atStartOfDay();
        LocalDateTime tomorrow = today.plusDays(1).atStartOfDay();
        LocalDateTime usualFrom = recentFrom.minusDays(BurnRateCalculator.USUAL_DAYS);

        Map<LocalDate, Long> spentByDate = new HashMap<>();
        transactionRepository.sumBlockSpentByDay(block.getId(), recentFrom, tomorrow)
                .forEach(day -> spentByDate.put(day.date(), day.total()));
        List<CategorySpent> recentInBlock = transactionRepository.sumBlockSpentByCategory(block.getId(), recentFrom, tomorrow);
        List<CategorySpent> usualAll = transactionRepository.sumSpentByCategory(block.getUser().getId(), usualFrom, recentFrom);

        Long usualDailyAvg = BurnRateCalculator.usualDailyAvg(recentInBlock, usualAll);
        List<DayAmount> series = BurnRateCalculator.series(spentByDate, today, usualDailyAvg);
        long dailyAvg = series.stream().mapToLong(DayAmount::amount).sum() / BurnRateCalculator.RECENT_DAYS;
        long remainingDays = block.getDueDate() == null ? 0 : Math.max(0, ChronoUnit.DAYS.between(today, block.getDueDate()) + 1);

        List<TopIncrease> topIncreases = BurnRateCalculator.topIncreases(recentInBlock, usualAll);
        long safeDaily = BurnRateCalculator.safeDaily(block.getBalance(), remainingDays);
        Long suggestionId = savingSuggestionId(block.getUser().getId(), topIncreases);
        List<String> actions = suggestionId == null ? List.of(FILL_FROM_OTHER) : List.of(FILL_FROM_OTHER, CREATE_SAVING_GOAL);

        NotificationType type = notification.getType();
        return new BurnRateDetailResponse(
                notification.getId(), type, type.isUrgent(),
                detailBlock(block, remainingDays),
                BurnRateCalculator.headline(BurnRateCalculator.fasterRate(dailyAvg, usualDailyAvg), dailyAvg),
                new BurnRateDetailResponse.Recent7Days(dailyAvg, usualDailyAvg, series),
                BurnRateCalculator.depletion(block.getBalance(), dailyAvg, today, block.getDueDate()),
                safeDaily,
                topIncreases,
                BurnRateCalculator.advice(safeDaily, topIncreases),
                actions,
                suggestionId,
                LocalDateTime.now(KST));
    }
}

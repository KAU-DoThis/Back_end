package com.dothis.fintris.transaction.service;

import com.dothis.fintris.account.entity.LinkedAccount;
import com.dothis.fintris.account.repository.LinkedAccountRepository;
import com.dothis.fintris.notification.service.BurnRateDetector;
import com.dothis.fintris.notification.service.FixedShortageDetector;
import com.dothis.fintris.notification.service.GoalDetector;
import com.dothis.fintris.notification.service.IncomeNotifier;
import com.dothis.fintris.notification.service.MonthEndShortageDetector;
import com.dothis.fintris.notification.service.OverAllocationDetector;
import com.dothis.fintris.transaction.dto.SyncStartResponse;
import com.dothis.fintris.transaction.dto.SyncStatus;
import com.dothis.fintris.transaction.dto.SyncStatusResponse;
import com.dothis.fintris.transaction.service.SyncStateRegistry.SyncState;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.TaskExecutor;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

// 수동 동기화를 요청 스레드가 기다리지 않도록 백그라운드로 돌리고, 진행 상태를 조회할 수 있게 한다
@Slf4j
@Service
public class ManualSyncService {

    private static final ZoneId KST = ZoneId.of("Asia/Seoul");
    private static final Duration MIN_INTERVAL = Duration.ofHours(1);

    private final LinkedAccountRepository linkedAccountRepository;
    private final TransactionSyncService transactionSyncService;
    private final SyncStateRegistry registry;
    private final TaskExecutor executor;
    private final BurnRateDetector burnRateDetector;
    private final TransactionClassifyService transactionClassifyService;
    private final FixedShortageDetector fixedShortageDetector;
    private final GoalDetector goalDetector;
    private final MonthEndShortageDetector monthEndShortageDetector;
    private final OverAllocationDetector overAllocationDetector;
    private final IncomeNotifier incomeNotifier;

    public ManualSyncService(LinkedAccountRepository linkedAccountRepository,
                             TransactionSyncService transactionSyncService,
                             SyncStateRegistry registry,
                             @Qualifier("applicationTaskExecutor") TaskExecutor executor,
                             BurnRateDetector burnRateDetector,
                             TransactionClassifyService transactionClassifyService,
                             FixedShortageDetector fixedShortageDetector,
                             GoalDetector goalDetector,
                             MonthEndShortageDetector monthEndShortageDetector,
                             OverAllocationDetector overAllocationDetector,
                             IncomeNotifier incomeNotifier) {
        this.linkedAccountRepository = linkedAccountRepository;
        this.transactionSyncService = transactionSyncService;
        this.registry = registry;
        this.executor = executor;
        this.burnRateDetector = burnRateDetector;
        this.transactionClassifyService = transactionClassifyService;
        this.fixedShortageDetector = fixedShortageDetector;
        this.goalDetector = goalDetector;
        this.monthEndShortageDetector = monthEndShortageDetector;
        this.overAllocationDetector = overAllocationDetector;
        this.incomeNotifier = incomeNotifier;
    }

    public SyncStartResponse start(Long userId) {
        List<LinkedAccount> targets = syncTargets(userId);
        LocalDateTime lastSyncedAt = oldestSyncedAt(targets).orElse(null);
        if (isFresh(targets)) {
            return new SyncStartResponse(SyncStatus.SKIPPED, lastSyncedAt);
        }
        // 이미 진행 중이면 새로 시작하지 않고 진행 중이라고만 알린다
        if (registry.tryStart(userId)) {
            try {
                executor.execute(() -> run(userId));
            } catch (RuntimeException e) {
                registry.fail(userId);
                throw e;
            }
        }
        return new SyncStartResponse(SyncStatus.IN_PROGRESS, lastSyncedAt);
    }

    // 정기 동기화용. 호출한 스레드에서 끝까지 돌리고, 이미 진행 중(수동 동기화 포함)이면 건너뛴다
    public void runScheduled(Long userId) {
        if (registry.tryStart(userId)) {
            run(userId);
        }
    }

    public SyncStatusResponse getStatus(Long userId) {
        SyncState state = registry.get(userId);
        return new SyncStatusResponse(state.status(),
                oldestSyncedAt(syncTargets(userId)).orElse(null), state.failedCount());
    }

    private void run(Long userId) {
        try {
            registry.finish(userId, transactionSyncService.syncUser(userId));
        } catch (RuntimeException e) {
            log.warn("수동 동기화 중 예외가 발생했습니다.");
            registry.fail(userId);
        }
        // 새 거래를 AI로 분류하고 물어볼 거래에 맥락 질문을 만든다. 실패해도 동기화 결과는 그대로 두고 다음 동기화가 다시 한다
        try {
            transactionClassifyService.classifyNew(userId);
        } catch (RuntimeException e) {
            log.warn("거래 분류 중 예외가 발생했습니다.");
        }
        try {
            incomeNotifier.notifyNew(userId);
        } catch (RuntimeException e) {
            log.warn("입금 알림 중 예외가 발생했습니다.");
        }
        // 새로 반영된 거래로 이상 징후를 본다. 감지가 실패해도 동기화 결과는 그대로 둔다 (F-09)
        try {
            burnRateDetector.detect(userId);
        } catch (RuntimeException e) {
            log.warn("소진 속도 감지 중 예외가 발생했습니다.");
        }
        try {
            fixedShortageDetector.detect(userId);
        } catch (RuntimeException e) {
            log.warn("고정지출 납부 부족 감지 중 예외가 발생했습니다.");
        }
        try {
            goalDetector.detect(userId);
        } catch (RuntimeException e) {
            log.warn("목표형 블록 감지 중 예외가 발생했습니다.");
        }
        try {
            monthEndShortageDetector.detect(userId);
        } catch (RuntimeException e) {
            log.warn("월말 부족 예측 중 예외가 발생했습니다.");
        }
        try {
            overAllocationDetector.detect(userId);
        } catch (RuntimeException e) {
            log.warn("배분 초과 감지 중 예외가 발생했습니다.");
        }
    }

    private List<LinkedAccount> syncTargets(Long userId) {
        return linkedAccountRepository.findAllByUser_IdAndDeletedAtIsNullOrderByCreatedAtAsc(userId);
    }

    // 동기화할 계좌·카드가 없거나, 모두 1시간 안에 동기화됐으면 건너뛴다
    private boolean isFresh(List<LinkedAccount> accounts) {
        LocalDateTime threshold = LocalDateTime.now(KST).minus(MIN_INTERVAL);
        return accounts.stream().allMatch(account ->
                account.getLastSyncedAt() != null && account.getLastSyncedAt().isAfter(threshold));
    }

    // 홈·연동 목록과 같은 기준으로 가장 오래된 시각을 보여 준다
    private Optional<LocalDateTime> oldestSyncedAt(List<LinkedAccount> accounts) {
        return accounts.stream().map(LinkedAccount::getLastSyncedAt).filter(Objects::nonNull)
                .min(LocalDateTime::compareTo);
    }
}

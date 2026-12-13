package com.dothis.fintris.saving.service;

import com.dothis.fintris.block.entity.Block;
import com.dothis.fintris.block.entity.BlockType;
import com.dothis.fintris.block.repository.BlockRepository;
import com.dothis.fintris.category.entity.Category;
import com.dothis.fintris.category.repository.CategoryRepository;
import com.dothis.fintris.global.exception.GeneralException;
import com.dothis.fintris.saving.code.SavingGoalErrorCode;
import com.dothis.fintris.saving.dto.SavingGoalCreateRequest;
import com.dothis.fintris.saving.dto.SavingGoalListResponse;
import com.dothis.fintris.saving.dto.SavingGoalResponse;
import com.dothis.fintris.saving.entity.SavingGoal;
import com.dothis.fintris.saving.entity.SavingGoalStatus;
import com.dothis.fintris.saving.entity.SuggestionStatus;
import com.dothis.fintris.saving.repository.SavingGoalRepository;
import com.dothis.fintris.saving.repository.SavingSuggestionRepository;
import com.dothis.fintris.transaction.repository.TransactionRepository;
import com.dothis.fintris.user.code.UserErrorCode;
import com.dothis.fintris.user.entity.User;
import com.dothis.fintris.user.repository.UserRepository;
import com.dothis.fintris.waitingfund.entity.WaitingFund;
import com.dothis.fintris.waitingfund.repository.WaitingFundRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

// 절약 목표 생성·조회·취소 (API 명세 v4 8장, 기능명세서 F-03). 확정은 SavingGoalConfirmService
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class SavingGoalService {

    private static final ZoneId KST = ZoneId.of("Asia/Seoul");
    private static final Set<SavingGoalStatus> LISTED =
            EnumSet.of(SavingGoalStatus.ACTIVE, SavingGoalStatus.CONFIRMED);

    private final SavingGoalRepository savingGoalRepository;
    private final CategoryRepository categoryRepository;
    private final BlockRepository blockRepository;
    private final UserRepository userRepository;
    private final TransactionRepository transactionRepository;
    private final WaitingFundRepository waitingFundRepository;
    private final SavingSuggestionRepository savingSuggestionRepository;

    @Transactional
    public SavingGoalResponse create(Long userId, SavingGoalCreateRequest request) {
        LocalDate today = LocalDate.now(KST);
        // 목표는 횟수나 금액 중 하나로 정한다. 둘 다 없거나 음수면 저장하지 않는다
        boolean byCount = request.targetCount() != null;
        if (byCount ? request.targetCount() < 0
                : request.targetAmount() == null || request.targetAmount() < 0) {
            throw GeneralException.of(SavingGoalErrorCode.SAVING_GOAL_INVALID_AMOUNT);
        }
        LocalDate startDate = request.startDate() != null ? request.startDate() : today;
        LocalDate endDate = request.endDate() != null ? request.endDate()
                : SavingGoalCalculator.defaultEndDate(startDate);
        // 이미 끝난 기간이나 거꾸로 된 기간은 저장하지 않는다
        if (endDate.isBefore(startDate) || endDate.isBefore(today)) {
            throw GeneralException.of(SavingGoalErrorCode.SAVING_GOAL_INVALID_PERIOD);
        }
        Category category = categoryRepository.findById(request.categoryId())
                .orElseThrow(() -> GeneralException.of(SavingGoalErrorCode.SAVING_GOAL_CATEGORY_NOT_FOUND));
        if (savingGoalRepository.existsByUser_IdAndCategory_IdAndStatus(userId, category.getId(),
                SavingGoalStatus.ACTIVE)) {
            throw GeneralException.of(SavingGoalErrorCode.SAVING_GOAL_DUPLICATE_CATEGORY);
        }
        Block linkedBlock = request.linkedBlockId() == null ? null : linkedBlock(userId, request.linkedBlockId());

        // 기준은 지난달 한 달의 지출과 결제 횟수 (팀 결정 11/25)
        SpentStats base = spent(userId, category.getId(),
                SavingGoalCalculator.baseFrom(startDate), SavingGoalCalculator.baseTo(startDate));
        // 횟수가 기준 이상이거나 금액이 기준 이상이면 아낄 돈이 없다. FE는 "예상 절약액 없음" 안내를 띄운다
        if (byCount ? request.targetCount() >= base.count() : request.targetAmount() >= base.amount()) {
            throw GeneralException.of(SavingGoalErrorCode.SAVING_GOAL_NO_EXPECTED_SAVING);
        }
        long targetAmount = byCount
                ? SavingGoalCalculator.targetAmountFor(base.amount(), base.count(), request.targetCount())
                : request.targetAmount();
        // 횟수가 줄어도 금액으로 아낄 게 없으면 막는다 (예: 지난달 결제를 더치페이로 다 돌려받아 내 몫이 0원)
        if (targetAmount >= base.amount()) {
            throw GeneralException.of(SavingGoalErrorCode.SAVING_GOAL_NO_EXPECTED_SAVING);
        }

        User user = userRepository.findById(userId)
                .orElseThrow(() -> GeneralException.of(UserErrorCode.USER_NOT_FOUND));
        SavingGoal goal = SavingGoal.builder()
                .user(user)
                .category(category)
                .activeKey(SavingGoal.activeKeyOf(userId, category.getId()))
                .baseAmount(base.amount())
                .baseCount(Math.toIntExact(base.count()))
                .targetAmount(targetAmount)
                .targetCount(request.targetCount())
                .startDate(startDate)
                .endDate(endDate)
                .linkedBlock(linkedBlock)
                .suggestionId(request.suggestionId())
                .build();
        // 위의 중복 검사는 순서대로 온 요청만 막는다. 동시에 온 요청(더블 클릭·재시도)은 유일 키가 막는다
        try {
            savingGoalRepository.saveAndFlush(goal);
        } catch (DataIntegrityViolationException e) {
            throw GeneralException.of(SavingGoalErrorCode.SAVING_GOAL_DUPLICATE_CATEGORY);
        }
        // 후보에서 만든 목표면 그 후보를 목록에서 뺀다. 남의 후보 ID는 무시한다
        if (request.suggestionId() != null) {
            savingSuggestionRepository.findById(request.suggestionId())
                    .filter(suggestion -> suggestion.isOwnedBy(userId))
                    .ifPresent(suggestion -> suggestion.changeStatus(SuggestionStatus.GOAL_SET));
        }
        return SavingGoalResponse.of(goal, spentSoFar(goal, today), SavingGoalStatus.ACTIVE);
    }

    // 진행 중·확정된 목표. 최근에 만든 순
    public SavingGoalListResponse getGoals(Long userId) {
        LocalDate today = LocalDate.now(KST);
        List<SavingGoal> goals = savingGoalRepository.findAllByUser_IdAndStatusInOrderByCreatedAtDescIdDesc(userId, LISTED);
        Set<Long> fundIds = goals.stream().map(SavingGoal::getWaitingFundId).filter(Objects::nonNull)
                .collect(Collectors.toSet());
        Set<Long> clearedFunds = waitingFundRepository.findAllById(fundIds).stream()
                .filter(fund -> fund.getAmount() == 0)
                .map(WaitingFund::getId)
                .collect(Collectors.toSet());
        return new SavingGoalListResponse(goals.stream()
                .map(goal -> SavingGoalResponse.of(goal, spentSoFar(goal, today), status(goal, clearedFunds)))
                .toList());
    }

    public SavingGoalResponse getGoal(Long userId, Long savingGoalId) {
        SavingGoal goal = findOwned(userId, savingGoalId);
        return toResponse(goal);
    }

    // 진행 중인 목표만 취소한다. 확정된 절약액은 이미 나눌 돈으로 옮겼으므로 되돌리지 않는다
    @Transactional
    public SavingGoalResponse cancel(Long userId, Long savingGoalId) {
        SavingGoal goal = findOwned(userId, savingGoalId);
        if (goal.getStatus() != SavingGoalStatus.ACTIVE) {
            throw GeneralException.of(SavingGoalErrorCode.SAVING_GOAL_NOT_ACTIVE);
        }
        goal.cancel();
        // 같은 때 스케줄러가 확정했으면 취소가 확정 결과를 덮어쓰지 않게 실패시킨다
        try {
            savingGoalRepository.flush();
        } catch (ObjectOptimisticLockingFailureException e) {
            throw GeneralException.of(SavingGoalErrorCode.SAVING_GOAL_NOT_ACTIVE);
        }
        return toResponse(goal);
    }

    private SavingGoalResponse toResponse(SavingGoal goal) {
        Set<Long> clearedFunds = goal.getWaitingFundId() == null ? Set.of()
                : waitingFundRepository.findById(goal.getWaitingFundId())
                .filter(fund -> fund.getAmount() == 0)
                .map(fund -> Set.of(fund.getId()))
                .orElse(Set.of());
        return SavingGoalResponse.of(goal, spentSoFar(goal, LocalDate.now(KST)), status(goal, clearedFunds));
    }

    // 확정 뒤 만든 절약분을 다 나눴으면 ALLOCATED로 보여 준다
    private SavingGoalStatus status(SavingGoal goal, Set<Long> clearedFunds) {
        if (goal.getStatus() == SavingGoalStatus.CONFIRMED && goal.getWaitingFundId() != null
                && clearedFunds.contains(goal.getWaitingFundId())) {
            return SavingGoalStatus.ALLOCATED;
        }
        return goal.getStatus();
    }

    // 확정됐으면 저장한 실제 지출·횟수, 진행 중이면 시작일부터 오늘까지 쓴 돈·횟수
    private SpentStats spentSoFar(SavingGoal goal, LocalDate today) {
        if (goal.getActualAmount() != null) {
            return new SpentStats(goal.getActualAmount(), goal.getActualCount() != null ? goal.getActualCount() : 0);
        }
        if (goal.getStatus() != SavingGoalStatus.ACTIVE || today.isBefore(goal.getStartDate())) {
            return SpentStats.EMPTY;
        }
        LocalDate until = today.isAfter(goal.getEndDate()) ? goal.getEndDate() : today;
        return spent(goal.getUser().getId(), goal.getCategory().getId(), goal.getStartDate(), until.plusDays(1));
    }

    // 소비 분석과 같은 조건(취소·소비 제외 거래 빼고 출금만)으로 센 카테고리 지출과 결제 건수. to는 포함하지 않는다
    // 다른 서비스가 프록시로 부르므로 public으로 둔다 (package-private이면 프록시에서 필드가 비어 있다)
    public SpentStats spent(Long userId, Long categoryId, LocalDate from, LocalDate to) {
        return transactionRepository.sumSpentByCategory(userId, from.atStartOfDay(), to.atStartOfDay()).stream()
                .filter(row -> categoryId.equals(row.categoryId()))
                .findFirst()
                .map(row -> new SpentStats(nullToZero(row.amount()), nullToZero(row.count())))
                .orElse(SpentStats.EMPTY);
    }

    private static long nullToZero(Long value) {
        return value != null ? value : 0;
    }

    private Block linkedBlock(Long userId, Long blockId) {
        return blockRepository.findByIdAndDeletedAtIsNull(blockId)
                .filter(block -> block.isOwnedBy(userId) && block.getType() == BlockType.GOAL)
                .orElseThrow(() -> GeneralException.of(SavingGoalErrorCode.SAVING_GOAL_INVALID_LINKED_BLOCK));
    }

    // 없으면 404, 남의 목표면 403. 취소한 목표는 없는 것으로 본다
    private SavingGoal findOwned(Long userId, Long savingGoalId) {
        SavingGoal goal = savingGoalRepository.findById(savingGoalId)
                .filter(found -> found.getStatus() != SavingGoalStatus.CANCELED)
                .orElseThrow(() -> GeneralException.of(SavingGoalErrorCode.SAVING_GOAL_NOT_FOUND));
        if (!goal.isOwnedBy(userId)) {
            throw GeneralException.of(SavingGoalErrorCode.SAVING_GOAL_FORBIDDEN);
        }
        return goal;
    }
}

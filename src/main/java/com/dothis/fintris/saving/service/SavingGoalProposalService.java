package com.dothis.fintris.saving.service;

import com.dothis.fintris.category.entity.Category;
import com.dothis.fintris.category.entity.CategoryType;
import com.dothis.fintris.category.repository.CategoryRepository;
import com.dothis.fintris.coach.dto.SavingGoalProposalCard;
import com.dothis.fintris.global.exception.GeneralException;
import com.dothis.fintris.saving.code.SavingGoalErrorCode;
import com.dothis.fintris.saving.code.SavingSuggestionErrorCode;
import com.dothis.fintris.saving.dto.SavingGoalDraftResponse;
import com.dothis.fintris.saving.entity.SavingGoalStatus;
import com.dothis.fintris.saving.entity.SavingSuggestion;
import com.dothis.fintris.saving.entity.SuggestionStatus;
import com.dothis.fintris.saving.repository.SavingGoalRepository;
import com.dothis.fintris.saving.repository.SavingSuggestionRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.Optional;

// 초불이가 제안한 절약 목표를 카드로 만든다. AI는 카테고리만 정하고, 기준·목표·예상 절약액은 POST /saving-goals와
// 같은 기준(지난달 지출·횟수)으로 여기서 계산한다. 만들 수 없으면 이유를 돌려주고 카드는 비운다
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class SavingGoalProposalService {

    private static final ZoneId KST = ZoneId.of("Asia/Seoul");
    // TBD(기획): 횟수 목표는 지난달 횟수의 2/3 (내림). 시안 예시 "6회 → 4회"에 맞췄다
    static final int COUNT_TARGET_NUMERATOR = 2;
    static final int COUNT_TARGET_DENOMINATOR = 3;
    // 횟수로 줄이자고 하려면 지난달에 이만큼은 써야 한다. 그보다 적으면 AI가 준 금액 목표를 쓴다
    static final int MIN_COUNT_FOR_COUNT_TARGET = 2;

    private final CategoryRepository categoryRepository;
    private final SavingGoalRepository savingGoalRepository;
    private final SavingSuggestionRepository savingSuggestionRepository;
    private final SavingGoalService savingGoalService;

    public enum Failure { CATEGORY_NOT_FOUND, ALREADY_ACTIVE, NO_EXPECTED_SAVING }

    public record Result(SavingGoalProposalCard card, Failure failure, String categoryName) {

        static Result failed(Failure failure, String categoryName) {
            return new Result(null, failure, categoryName);
        }
    }

    // categoryId가 없으면 categoryCode로 찾는다. aiTargetAmount는 지난달 1회 이하라 횟수로 못 줄일 때만 쓴다
    public Result propose(Long userId, Long categoryId, String categoryCode, Long aiTargetAmount) {
        Optional<Category> found = categoryId != null ? categoryRepository.findById(categoryId)
                : Optional.ofNullable(categoryCode).flatMap(categoryRepository::findByCode);
        Category category = found.filter(c -> c.getCategoryType() == CategoryType.EXPENSE).orElse(null);
        if (category == null) {
            return Result.failed(Failure.CATEGORY_NOT_FOUND, null);
        }
        if (savingGoalRepository.existsByUser_IdAndCategory_IdAndStatus(userId, category.getId(),
                SavingGoalStatus.ACTIVE)) {
            return Result.failed(Failure.ALREADY_ACTIVE, category.getName());
        }

        Plan plan = plan(userId, category.getId());
        Integer targetCount = plan.targetCount();
        long targetAmount;
        if (targetCount != null) {
            targetAmount = plan.targetAmount();
        } else if (aiTargetAmount != null && aiTargetAmount >= 0) {
            targetAmount = aiTargetAmount;
        } else {
            return Result.failed(Failure.NO_EXPECTED_SAVING, category.getName());
        }
        // POST /saving-goals와 같은 조건: 목표가 지난달 지출보다 작아야 아낄 돈이 있다
        if (targetAmount >= plan.base().amount()) {
            return Result.failed(Failure.NO_EXPECTED_SAVING, category.getName());
        }

        SpentStats base = plan.base();
        SavingGoalProposalCard card = new SavingGoalProposalCard(SavingGoalProposalCard.TYPE,
                category.getId(), category.getName(), targetCount, targetAmount, plan.startDate(), plan.endDate(),
                pendingSuggestionId(userId, category.getId(), plan.startDate()),
                base.amount(), Math.toIntExact(base.count()),
                SavingGoalCalculator.averageAmount(base.amount(), base.count()),
                SavingGoalCalculator.expectedSaving(base.amount(), targetAmount));
        return new Result(card, null, category.getName());
    }

    // 12 절약 목표 설정 화면 초기값 (GET /saving-goals/draft). 초불이 제안 카드와 같은 계산이다
    // suggestionId가 있으면 그 후보의 카테고리, 없으면 categoryId. 횟수로 추천할 수 없으면 목표는 비워 두고 기준만 준다
    public SavingGoalDraftResponse draft(Long userId, Long categoryId, Long suggestionId) {
        Category category;
        if (suggestionId != null) {
            SavingSuggestion suggestion = savingSuggestionRepository.findById(suggestionId)
                    .orElseThrow(() -> GeneralException.of(SavingSuggestionErrorCode.SAVING_SUGGESTION_NOT_FOUND));
            if (!suggestion.isOwnedBy(userId)) {
                throw GeneralException.of(SavingSuggestionErrorCode.SAVING_SUGGESTION_FORBIDDEN);
            }
            category = suggestion.getCategory();
        } else {
            category = Optional.ofNullable(categoryId).flatMap(categoryRepository::findById)
                    .filter(c -> c.getCategoryType() == CategoryType.EXPENSE)
                    .orElseThrow(() -> GeneralException.of(SavingGoalErrorCode.SAVING_GOAL_CATEGORY_NOT_FOUND));
        }
        if (savingGoalRepository.existsByUser_IdAndCategory_IdAndStatus(userId, category.getId(),
                SavingGoalStatus.ACTIVE)) {
            throw GeneralException.of(SavingGoalErrorCode.SAVING_GOAL_DUPLICATE_CATEGORY);
        }

        Plan plan = plan(userId, category.getId());
        SpentStats base = plan.base();
        boolean suggested = plan.targetCount() != null && plan.targetAmount() < base.amount();
        Long targetAmount = suggested ? plan.targetAmount() : null;
        return new SavingGoalDraftResponse(category.getId(), category.getName(),
                suggested ? plan.targetCount() : null, targetAmount, plan.startDate(), plan.endDate(),
                suggestionId != null ? suggestionId : pendingSuggestionId(userId, category.getId(), plan.startDate()),
                base.amount(), Math.toIntExact(base.count()),
                SavingGoalCalculator.averageAmount(base.amount(), base.count()),
                targetAmount == null ? null : SavingGoalCalculator.expectedSaving(base.amount(), targetAmount));
    }

    // 기간은 오늘부터 기본 기간, 기준은 지난달 지출. 지난달에 2번 이상 썼으면 횟수 목표(2/3, 내림)와 그 금액을 정한다
    private record Plan(LocalDate startDate, LocalDate endDate, SpentStats base, Integer targetCount,
                        Long targetAmount) {
    }

    private Plan plan(Long userId, Long categoryId) {
        LocalDate startDate = LocalDate.now(KST);
        LocalDate endDate = SavingGoalCalculator.defaultEndDate(startDate);
        SpentStats base = savingGoalService.spent(userId, categoryId,
                SavingGoalCalculator.baseFrom(startDate), SavingGoalCalculator.baseTo(startDate));
        if (base.count() < MIN_COUNT_FOR_COUNT_TARGET) {
            return new Plan(startDate, endDate, base, null, null);
        }
        int targetCount = Math.toIntExact(base.count() * COUNT_TARGET_NUMERATOR / COUNT_TARGET_DENOMINATOR);
        return new Plan(startDate, endDate, base, targetCount,
                SavingGoalCalculator.targetAmountFor(base.amount(), base.count(), targetCount));
    }

    private Long pendingSuggestionId(Long userId, Long categoryId, LocalDate today) {
        return savingSuggestionRepository.findAllByUser_IdAndBaseMonth(userId, YearMonth.from(today).toString())
                .stream()
                .filter(suggestion -> suggestion.getCategory().getId().equals(categoryId)
                        && suggestion.getStatus() == SuggestionStatus.PENDING)
                .map(SavingSuggestion::getId)
                .findFirst()
                .orElse(null);
    }
}

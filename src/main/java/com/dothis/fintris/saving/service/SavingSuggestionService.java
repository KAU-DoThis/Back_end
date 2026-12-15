package com.dothis.fintris.saving.service;

import com.dothis.fintris.analysis.dto.SpendingAnalysisResponse.CompareTo;
import com.dothis.fintris.analysis.dto.SpendingAnalysisResponse.Recurring;
import com.dothis.fintris.analysis.service.RecurringSpendingFinder;
import com.dothis.fintris.analysis.service.SpendingAnalysisService;
import com.dothis.fintris.dutchpay.repository.DutchPayTransactionRepository;
import com.dothis.fintris.global.exception.GeneralException;
import com.dothis.fintris.saving.code.SavingSuggestionErrorCode;
import com.dothis.fintris.saving.dto.SavingSuggestionListResponse;
import com.dothis.fintris.saving.dto.SavingSuggestionListResponse.ExcludedItem;
import com.dothis.fintris.saving.dto.SavingSuggestionListResponse.Item;
import com.dothis.fintris.saving.dto.SavingSuggestionStatusResponse;
import com.dothis.fintris.saving.entity.SavingGoalStatus;
import com.dothis.fintris.saving.entity.SavingSuggestion;
import com.dothis.fintris.saving.entity.SuggestionStatus;
import com.dothis.fintris.saving.repository.SavingGoalRepository;
import com.dothis.fintris.saving.repository.SavingSuggestionRepository;
import com.dothis.fintris.saving.service.SavingSuggestionFinder.Candidate;
import com.dothis.fintris.saving.service.SavingSuggestionFinder.Result;
import com.dothis.fintris.transaction.entity.Transaction;
import com.dothis.fintris.transaction.repository.TransactionRepository;
import com.dothis.fintris.user.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

// 절약 후보 목록·관심 없음 (API 명세 v4 8장, 기능명세서 F-02)
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class SavingSuggestionService {

    private static final ZoneId KST = ZoneId.of("Asia/Seoul");
    // 반복 소비 판정은 소비 분석과 같이 고정지출을 빼야 해서 앞 3달치를 함께 본다
    private static final int RECURRING_HISTORY_MONTHS = 3;

    private final TransactionRepository transactionRepository;
    private final DutchPayTransactionRepository dutchPayTransactionRepository;
    private final RecurringSpendingFinder recurringSpendingFinder;
    private final SavingSuggestionRepository savingSuggestionRepository;
    private final SavingGoalRepository savingGoalRepository;
    private final UserRepository userRepository;

    // 조회 때마다 다시 계산하고, 같은 달·카테고리 후보는 같은 행을 고쳐 ID를 유지한다
    // 목표 설정한 후보와 진행 중인 절약 목표가 있는 카테고리는 보여주지 않는다. 관심 없음 후보는 status로 구분해 뒤에 둔다
    @Transactional
    public SavingSuggestionListResponse getSuggestions(Long userId) {
        LocalDate today = LocalDate.now(KST);
        YearMonth month = YearMonth.from(today);
        CompareTo compareTo = SpendingAnalysisService.compareTo(month.minusMonths(1), today.getDayOfMonth(), true);
        LocalDate from = month.atDay(1);

        List<Transaction> history = transactionRepository.findSpent(userId,
                from.minusMonths(RECURRING_HISTORY_MONTHS).atStartOfDay(), today.plusDays(1).atStartOfDay());
        Map<Long, Long> myShares = myShares(history);
        List<Transaction> current = history.stream().filter(t -> !t.getOccurredAt().toLocalDate().isBefore(from)).toList();
        List<Transaction> previous = history.stream()
                .filter(t -> !t.getOccurredAt().toLocalDate().isBefore(compareTo.from())
                        && !t.getOccurredAt().toLocalDate().isAfter(compareTo.to()))
                .toList();
        Set<String> repeatNames = recurringSpendingFinder
                .find(history.stream().filter(t -> !t.isSavingExcluded()).toList(), from, myShares).stream()
                .filter(recurring -> "REPEAT".equals(recurring.kind()))
                .map(Recurring::label)
                .collect(Collectors.toSet());
        Result result = SavingSuggestionFinder.find(current, previous, repeatNames, myShares);

        Set<Long> goalCategoryIds = savingGoalRepository
                .findAllByUser_IdAndStatusInOrderByCreatedAtDescIdDesc(userId, EnumSet.of(SavingGoalStatus.ACTIVE))
                .stream().map(goal -> goal.getCategory().getId()).collect(Collectors.toSet());
        Map<Long, SavingSuggestion> saved = savingSuggestionRepository.findAllByUser_IdAndBaseMonth(userId, month.toString())
                .stream().collect(Collectors.toMap(s -> s.getCategory().getId(), Function.identity()));

        List<Item> items = new ArrayList<>();
        for (Candidate candidate : result.candidates()) {
            if (goalCategoryIds.contains(candidate.category().getId())) {
                continue;
            }
            SavingSuggestion suggestion = saved.get(candidate.category().getId());
            if (suggestion == null) {
                suggestion = savingSuggestionRepository.save(SavingSuggestion.builder()
                        .user(userRepository.getReferenceById(userId))
                        .category(candidate.category())
                        .baseMonth(month.toString())
                        .reason(candidate.reason())
                        .action(candidate.action())
                        .baseAmount(candidate.baseAmount())
                        .expectedSaving(candidate.expectedSaving())
                        .build());
            } else {
                suggestion.refresh(candidate.reason(), candidate.action(), candidate.baseAmount(),
                        candidate.expectedSaving());
            }
            // 관심 없음(DISMISSED)도 앱이 따로 보여 주고 되돌릴 수 있게 내려 준다. 목표로 만든 후보(GOAL_SET)는 뺀다
            if (suggestion.getStatus() != SuggestionStatus.GOAL_SET) {
                items.add(Item.of(suggestion, candidate));
            }
        }
        // 대기(PENDING)를 먼저, 관심 없음은 뒤에 둔다 (각각은 후보 순서 그대로)
        items.sort(Comparator.comparing(item -> item.status() != SuggestionStatus.PENDING));
        return new SavingSuggestionListResponse(items, result.excluded().stream().map(ExcludedItem::from).toList());
    }

    // 관심 없음(DISMISSED)과 되돌리기(PENDING)만 받는다. 목표로 만든 후보는 바꾸지 않는다
    @Transactional
    public SavingSuggestionStatusResponse changeStatus(Long userId, Long suggestionId, SuggestionStatus status) {
        if (status == SuggestionStatus.GOAL_SET) {
            throw GeneralException.of(SavingSuggestionErrorCode.SAVING_SUGGESTION_INVALID_STATUS);
        }
        SavingSuggestion suggestion = savingSuggestionRepository.findById(suggestionId)
                .orElseThrow(() -> GeneralException.of(SavingSuggestionErrorCode.SAVING_SUGGESTION_NOT_FOUND));
        if (!suggestion.isOwnedBy(userId)) {
            throw GeneralException.of(SavingSuggestionErrorCode.SAVING_SUGGESTION_FORBIDDEN);
        }
        if (suggestion.getStatus() == SuggestionStatus.GOAL_SET) {
            throw GeneralException.of(SavingSuggestionErrorCode.SAVING_SUGGESTION_GOAL_SET);
        }
        suggestion.changeStatus(status);
        return new SavingSuggestionStatusResponse(suggestion.getId(), suggestion.getStatus());
    }

    // 더치페이 결제는 내 몫만 쓴 돈으로 센다 (N-06)
    private Map<Long, Long> myShares(List<Transaction> history) {
        if (history.isEmpty()) {
            return Map.of();
        }
        Map<Long, Long> shares = new HashMap<>();
        dutchPayTransactionRepository.findAllByTransaction_IdIn(history.stream().map(Transaction::getId).toList())
                .stream().filter(link -> link.getMyShare() != null)
                .forEach(link -> shares.put(link.getTransaction().getId(), link.getMyShare()));
        return shares;
    }
}

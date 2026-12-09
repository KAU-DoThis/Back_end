package com.dothis.fintris.saving.service;

import com.dothis.fintris.analysis.service.RecurringSpendingFinder;
import com.dothis.fintris.category.entity.Category;
import com.dothis.fintris.saving.entity.SuggestionReason;
import com.dothis.fintris.transaction.entity.Transaction;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.ToLongFunction;
import java.util.stream.Collectors;

// 절약 후보 계산 (기능명세서 F-02, API 명세 v4 8장). 이번 달 1일~오늘을 지난달 같은 기간과 비교한다
// - INCREASED / REPEATED: 줄일 수 있는 카테고리(반복 소비와 같은 5개) 중 지난달보다 늘어난 것.
//   예상 절약액은 늘어난 만큼만 (2026-11-24 임시 결정, 바꾸려면 expectedSaving만 고친다)
// - DUPLICATE: 구독료 가맹점이 2곳 이상이면 가장 비싼 하나만 남기고 나머지를 아낀다
// - 야근으로 답한 거래(Transaction.isSavingExcluded)는 후보 계산에서 빼고 excluded로 따로 보여준다
public final class SavingSuggestionFinder {

    private static final String SUBSCRIPTION_CODE = "SUBSCRIPTION";
    static final String EXCLUDED_REASON = "야근·업무로 답해서 줄일 수 없는 지출로 봤어요";

    private SavingSuggestionFinder() {
    }

    public record Candidate(Category category, SuggestionReason reason, String reasonLabel, String action,
                            long baseAmount, String baseCount, long expectedSaving) {
    }

    public record Excluded(String label, long amount, String reason, List<Long> transactionIds) {
    }

    public record Result(List<Candidate> candidates, List<Excluded> excluded) {
    }

    // current·previous: 이번 기간·지난 기간 쓴 돈 거래. repeatCategoryNames: 소비 분석 반복 소비(REPEAT) 카테고리 이름
    // myShares: 더치페이 결제의 내 몫 (거래 ID → 금액)
    public static Result find(List<Transaction> current, List<Transaction> previous,
                              Set<String> repeatCategoryNames, Map<Long, Long> myShares) {
        ToLongFunction<Transaction> amountOf = t -> {
            Long share = t.getId() == null ? null : myShares.get(t.getId());
            return share != null ? share : t.getAmount();
        };
        List<Transaction> excludedTransactions = current.stream().filter(Transaction::isSavingExcluded).toList();
        Map<Long, List<Transaction>> now = byCategory(current.stream().filter(t -> !t.isSavingExcluded()).toList());
        Map<Long, List<Transaction>> before = byCategory(previous.stream().filter(t -> !t.isSavingExcluded()).toList());

        List<Candidate> candidates = new ArrayList<>();
        now.forEach((categoryId, transactions) -> {
            Category category = transactions.getFirst().getCategory();
            long amount = transactions.stream().mapToLong(amountOf).sum();
            if (SUBSCRIPTION_CODE.equals(category.getCode())) {
                Candidate duplicate = duplicate(category, transactions, amount, amountOf);
                if (duplicate != null) {
                    candidates.add(duplicate);
                }
                return;
            }
            if (!RecurringSpendingFinder.REPEAT_CATEGORY_CODES.contains(category.getCode())) {
                return;
            }
            List<Transaction> last = before.getOrDefault(categoryId, List.of());
            long previousAmount = last.stream().mapToLong(amountOf).sum();
            long saving = expectedSaving(amount, previousAmount);
            if (saving <= 0) {
                return;
            }
            boolean repeated = repeatCategoryNames.contains(category.getName());
            candidates.add(new Candidate(category,
                    repeated ? SuggestionReason.REPEATED : SuggestionReason.INCREASED,
                    repeated ? "반복 소비" : increasedLabel(amount, previousAmount),
                    action(transactions.size(), last.size(), saving),
                    amount, "이번 달 " + transactions.size() + "회", saving));
        });
        candidates.sort(Comparator.comparingLong(Candidate::expectedSaving).reversed());
        return new Result(candidates, excluded(excludedTransactions, amountOf));
    }

    // 지난달 같은 기간보다 늘어난 만큼만 줄이자고 한다
    static long expectedSaving(long amount, long previousAmount) {
        return Math.max(0, amount - previousAmount);
    }

    static String increasedLabel(long amount, long previousAmount) {
        if (previousAmount == 0) {
            return "지난달 같은 기간엔 없던 지출";
        }
        return "지난달 같은 기간보다 +" + Math.round((amount - previousAmount) * 100.0 / previousAmount) + "%";
    }

    // 횟수가 늘었으면 지난달 횟수로 돌아가자고 하고, 아니면 한 번에 쓰는 돈이 커진 것이라 금액으로 말한다
    static String action(int count, int previousCount, long saving) {
        if (count > previousCount) {
            return count + "회 → " + previousCount + "회로 줄이기";
        }
        return String.format("%,d원 덜 쓰기", saving);
    }

    private static Candidate duplicate(Category category, List<Transaction> transactions, long amount,
                                       ToLongFunction<Transaction> amountOf) {
        // 가맹점 이름이 없는 구독은 어느 서비스인지 몰라 겹침 판단에서 뺀다. 띄어쓰기만 다른 이름은 같은 곳
        Map<String, Long> byMerchant = transactions.stream()
                .filter(t -> t.getMerchantOrPayee() != null)
                .collect(Collectors.groupingBy(t -> t.getMerchantOrPayee().replaceAll("\\s+", ""),
                        Collectors.summingLong(amountOf)));
        if (byMerchant.size() < 2) {
            return null;
        }
        long kept = byMerchant.values().stream().mapToLong(Long::longValue).max().orElse(0);
        String keepOne = byMerchant.size() + "개 중 1개만 유지하기";
        return new Candidate(category, SuggestionReason.DUPLICATE, keepOne, keepOne, amount, null, amount - kept);
    }

    private static List<Excluded> excluded(List<Transaction> transactions, ToLongFunction<Transaction> amountOf) {
        Map<String, List<Transaction>> byName = transactions.stream()
                .collect(Collectors.groupingBy(t -> t.getCategory() != null ? t.getCategory().getName() : "미분류",
                        LinkedHashMap::new, Collectors.toList()));
        return byName.entrySet().stream()
                .map(entry -> new Excluded(entry.getKey() + " " + entry.getValue().size() + "건",
                        entry.getValue().stream().mapToLong(amountOf).sum(), EXCLUDED_REASON,
                        entry.getValue().stream().map(Transaction::getId).toList()))
                .toList();
    }

    // 미분류는 무엇을 줄일지 말할 수 없어 뺀다
    private static Map<Long, List<Transaction>> byCategory(List<Transaction> transactions) {
        return transactions.stream()
                .filter(t -> t.getCategory() != null)
                .collect(Collectors.groupingBy(t -> t.getCategory().getId(), LinkedHashMap::new, Collectors.toList()));
    }
}

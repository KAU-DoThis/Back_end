package com.dothis.fintris.coach.service;

import com.dothis.fintris.account.entity.LinkedAccount;
import com.dothis.fintris.category.entity.Category;
import com.dothis.fintris.category.repository.CategoryRepository;
import com.dothis.fintris.coach.client.CoachFinanceSnapshot;
import com.dothis.fintris.dutchpay.entity.DutchPayTransaction;
import com.dothis.fintris.dutchpay.repository.DutchPayTransactionRepository;
import com.dothis.fintris.saving.service.SavingGoalService;
import com.dothis.fintris.transaction.entity.Transaction;
import com.dothis.fintris.transaction.repository.TransactionRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

// 초불이 채팅 요청에 넣을 소비 자료를 만든다 ("지난달 배달비 얼마 썼어?", "카페 줄이는 목표 세워줘")
// 거래: 3달 전 1일부터 오늘까지(지난달·최근 3달 분석이 되게). 많으면 최신 거래부터 MAX_TRANSACTIONS건만 보내고 complete=false
// AI는 형식이 어긋난 값이 하나라도 있으면 요청 전체를 422로 거절하므로, 문자열은 여기서 AI 규칙에 맞게 다듬는다
@Component
@RequiredArgsConstructor
public class CoachFinanceSnapshotBuilder {

    // AI 한도는 3,000건·요청 2MB. 가맹점 이름이 길어도 2MB를 넘지 않게 여유를 둔다
    static final int MAX_TRANSACTIONS = 2_000;
    static final int ANALYSIS_MONTHS = 3;
    private static final int MAX_LABEL_LENGTH = 255;
    private static final String SELF_TRANSFER = "SELF_TRANSFER";

    private final TransactionRepository transactionRepository;
    private final DutchPayTransactionRepository dutchPayTransactionRepository;
    private final CategoryRepository categoryRepository;
    private final SavingGoalService savingGoalService;

    @Transactional(readOnly = true)
    public CoachFinanceSnapshot build(Long userId, LocalDate today) {
        LocalDate from = today.minusMonths(ANALYSIS_MONTHS).withDayOfMonth(1);
        List<Transaction> rows = transactionRepository.findRecentForCoach(userId, from.atStartOfDay(),
                today.plusDays(1).atStartOfDay(), PageRequest.of(0, MAX_TRANSACTIONS + 1));
        boolean complete = rows.size() <= MAX_TRANSACTIONS;
        if (!complete) {
            // 최신순이라 뒤쪽(오래된 거래)을 자르고, 기간 시작을 남은 거래 중 가장 이른 날로 당긴다
            rows = rows.subList(0, MAX_TRANSACTIONS);
            from = rows.getLast().getOccurredAt().toLocalDate();
        }

        Map<Long, Long> myShares = myShares(rows);
        List<CoachFinanceSnapshot.Transaction> transactions = new ArrayList<>(rows.size());
        for (Transaction row : rows) {
            transactions.add(toTransaction(row, myShares.get(row.getId())));
        }
        List<CoachFinanceSnapshot.Category> categories = categoryRepository.findAllByOrderByDisplayOrderAsc().stream()
                .map(category -> new CoachFinanceSnapshot.Category(category.getId(), category.getCode(),
                        category.getName(), category.getCategoryType().name()))
                .toList();
        return new CoachFinanceSnapshot(new CoachFinanceSnapshot.Coverage(from, today, complete), transactions,
                categories, savingGoalService.getGoals(userId).savingGoals());
    }

    // 더치페이에 묶인 결제의 내 몫. AI는 내 몫이 거래 금액보다 크면 거절하므로 그런 값은 보내지 않는다
    private Map<Long, Long> myShares(List<Transaction> rows) {
        if (rows.isEmpty()) {
            return Map.of();
        }
        Map<Long, Long> amounts = rows.stream().collect(Collectors.toMap(Transaction::getId, Transaction::getAmount));
        return dutchPayTransactionRepository.findAllByTransaction_IdIn(amounts.keySet()).stream()
                .filter(link -> link.getMyShare() != null && link.getMyShare() >= 0
                        && link.getMyShare() <= amounts.get(link.getTransaction().getId()))
                .collect(Collectors.toMap(link -> link.getTransaction().getId(), DutchPayTransaction::getMyShare,
                        (first, second) -> first));
    }

    private static CoachFinanceSnapshot.Transaction toTransaction(Transaction row, Long myShare) {
        Category category = row.getCategory();
        LinkedAccount account = row.getLinkedAccount();
        return new CoachFinanceSnapshot.Transaction(
                row.getId(),
                row.getOccurredAt(),
                Math.max(0, row.getAmount()),
                row.getDirection().name(),
                label(row.getMerchantOrPayee()),
                account == null ? null : account.getType().name(),
                category == null ? null
                        : new CoachFinanceSnapshot.CategoryRef(category.getId(), category.getCode(), label(category.getName())),
                row.getStatus() == null ? null : row.getStatus().name(),
                row.getClassifiedBy() == null ? null : row.getClassifiedBy().name(),
                label(row.getContextTag()),
                row.isExcluded(),
                row.isCanceled(),
                category != null && SELF_TRANSFER.equals(category.getCode()),
                myShare == null ? null : new CoachFinanceSnapshot.DutchPay(myShare),
                row.getBlock() == null || label(row.getBlock().getName()) == null ? null
                        : new CoachFinanceSnapshot.BlockRef(row.getBlock().getId(), label(row.getBlock().getName())));
    }

    // AI 문자열 규칙: 제어·서식 문자 없음, 앞뒤 공백 제거 후 1~255자. 비면 null로 보낸다
    static String label(String value) {
        if (value == null) {
            return null;
        }
        String cleaned = value.replaceAll("[\\p{Cc}\\p{Cf}\\p{Cs}]", " ").strip();
        if (cleaned.isEmpty()) {
            return null;
        }
        if (cleaned.codePointCount(0, cleaned.length()) > MAX_LABEL_LENGTH) {
            cleaned = cleaned.substring(0, cleaned.offsetByCodePoints(0, MAX_LABEL_LENGTH)).strip();
        }
        return cleaned;
    }
}

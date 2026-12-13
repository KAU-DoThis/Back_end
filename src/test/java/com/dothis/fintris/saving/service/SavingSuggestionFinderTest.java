package com.dothis.fintris.saving.service;

import com.dothis.fintris.category.entity.Category;
import com.dothis.fintris.category.entity.CategoryType;
import com.dothis.fintris.saving.entity.SuggestionReason;
import com.dothis.fintris.saving.service.SavingSuggestionFinder.Candidate;
import com.dothis.fintris.saving.service.SavingSuggestionFinder.Excluded;
import com.dothis.fintris.saving.service.SavingSuggestionFinder.Result;
import com.dothis.fintris.transaction.entity.Transaction;
import com.dothis.fintris.transaction.entity.TransactionDirection;
import com.dothis.fintris.transaction.entity.TransactionSource;
import com.dothis.fintris.transaction.entity.TransactionStatus;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class SavingSuggestionFinderTest {

    private static final Category DELIVERY = category(2L, "DELIVERY_DINING", "배달/외식");
    private static final Category CAFE = category(3L, "CAFE", "카페/간식");
    private static final Category TRANSPORT = category(4L, "TRANSPORT", "교통");
    private static final Category SUBSCRIPTION = category(11L, "SUBSCRIPTION", "구독료");

    private long nextId = 1;

    private static Category category(Long id, String code, String name) {
        return Category.builder().id(id).code(code).name(name).categoryType(CategoryType.EXPENSE).build();
    }

    private Transaction spent(Category category, String merchant, long amount) {
        Transaction t = Transaction.builder().occurredAt(LocalDateTime.of(2026, 12, 1, 20, 0)).amount(amount)
                .direction(TransactionDirection.OUT).merchantOrPayee(merchant).category(category)
                .source(TransactionSource.CODEF).status(TransactionStatus.CONFIRMED).build();
        ReflectionTestUtils.setField(t, "id", nextId++);
        return t;
    }

    private List<Transaction> times(int count, Category category, long amount) {
        List<Transaction> list = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            list.add(spent(category, "가게", amount));
        }
        return list;
    }

    @Test
    @DisplayName("지난달보다 늘어난 카테고리는 늘어난 만큼을 예상 절약액으로 하고, 횟수가 늘었으면 지난달 횟수로 줄이자고 한다")
    void increased() {
        Result result = SavingSuggestionFinder.find(times(6, DELIVERY, 14_000), times(4, DELIVERY, 14_000),
                Set.of(), Map.of());

        assertThat(result.candidates()).containsExactly(new Candidate(DELIVERY, SuggestionReason.INCREASED,
                "지난달 같은 기간보다 +50%", "6회 → 4회로 줄이기", 84_000, "이번 달 6회", 28_000));
    }

    @Test
    @DisplayName("반복 소비 카테고리면 REPEATED, 횟수가 그대로면 금액으로 말한다")
    void repeated() {
        Result result = SavingSuggestionFinder.find(times(5, CAFE, 6_000), times(5, CAFE, 5_000),
                Set.of("카페/간식"), Map.of());

        assertThat(result.candidates()).containsExactly(new Candidate(CAFE, SuggestionReason.REPEATED,
                "반복 소비", "5,000원 덜 쓰기", 30_000, "이번 달 5회", 5_000));
    }

    @Test
    @DisplayName("줄지 않았거나 필수 지출 카테고리면 후보가 아니다")
    void notCandidate() {
        List<Transaction> current = new ArrayList<>(times(3, CAFE, 5_000));
        current.addAll(times(10, TRANSPORT, 10_000));
        List<Transaction> previous = times(3, CAFE, 5_000);

        assertThat(SavingSuggestionFinder.find(current, previous, Set.of(), Map.of()).candidates()).isEmpty();
    }

    @Test
    @DisplayName("구독이 2곳 이상이면 가장 비싼 하나만 남기는 만큼 아낀다")
    void duplicate() {
        List<Transaction> current = List.of(spent(SUBSCRIPTION, "넷플릭스", 17_000), spent(SUBSCRIPTION, "티빙", 10_000));

        assertThat(SavingSuggestionFinder.find(current, List.of(), Set.of(), Map.of()).candidates())
                .containsExactly(new Candidate(SUBSCRIPTION, SuggestionReason.DUPLICATE,
                        "2개 중 1개만 유지하기", "2개 중 1개만 유지하기", 27_000, null, 10_000));
    }

    @Test
    @DisplayName("야근으로 답한 거래는 후보 계산에서 빼고 excluded로 보여준다. 다시 넣은 거래는 계산에 들어간다")
    void excludedOvertime() {
        List<Transaction> current = new ArrayList<>(times(4, DELIVERY, 10_000));
        Transaction overtime = spent(DELIVERY, "배민", 23_000);
        ReflectionTestUtils.setField(overtime, "contextTag", "야근");
        Transaction reincluded = spent(DELIVERY, "배민", 5_000);
        ReflectionTestUtils.setField(reincluded, "contextTag", "야근");
        reincluded.includeInSaving();
        current.add(overtime);
        current.add(reincluded);

        Result result = SavingSuggestionFinder.find(current, times(4, DELIVERY, 10_000), Set.of(), Map.of());

        assertThat(result.candidates()).extracting(Candidate::expectedSaving).containsExactly(5_000L);
        assertThat(result.excluded()).containsExactly(new Excluded("배달/외식 1건", 23_000,
                SavingSuggestionFinder.EXCLUDED_REASON, List.of(overtime.getId())));
    }

    @Test
    @DisplayName("더치페이 결제는 내 몫으로 센다. 내 몫으로 보면 늘지 않았으면 후보가 아니다")
    void myShare() {
        List<Transaction> current = times(2, DELIVERY, 30_000);

        Result result = SavingSuggestionFinder.find(current, times(2, DELIVERY, 20_000), Set.of(),
                Map.of(current.getFirst().getId(), 10_000L));

        assertThat(result.candidates()).isEmpty();
    }
}

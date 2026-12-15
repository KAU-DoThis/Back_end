package com.dothis.fintris.saving.service;

import com.dothis.fintris.analysis.service.RecurringSpendingFinder;
import com.dothis.fintris.category.entity.Category;
import com.dothis.fintris.category.entity.CategoryType;
import com.dothis.fintris.dutchpay.repository.DutchPayTransactionRepository;
import com.dothis.fintris.global.exception.GeneralException;
import com.dothis.fintris.saving.code.SavingSuggestionErrorCode;
import com.dothis.fintris.saving.dto.SavingSuggestionListResponse;
import com.dothis.fintris.saving.entity.SavingGoal;
import com.dothis.fintris.saving.entity.SavingSuggestion;
import com.dothis.fintris.saving.entity.SuggestionReason;
import com.dothis.fintris.saving.entity.SuggestionStatus;
import com.dothis.fintris.saving.repository.SavingGoalRepository;
import com.dothis.fintris.saving.repository.SavingSuggestionRepository;
import com.dothis.fintris.transaction.entity.Transaction;
import com.dothis.fintris.transaction.entity.TransactionDirection;
import com.dothis.fintris.transaction.entity.TransactionSource;
import com.dothis.fintris.transaction.entity.TransactionStatus;
import com.dothis.fintris.transaction.repository.TransactionRepository;
import com.dothis.fintris.transaction.service.RecurringPaymentDetector;
import com.dothis.fintris.user.entity.AuthProvider;
import com.dothis.fintris.user.entity.User;
import com.dothis.fintris.user.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SavingSuggestionServiceTest {

    private static final Long USER_ID = 1L;
    private static final LocalDate TODAY = LocalDate.now(ZoneId.of("Asia/Seoul"));
    private static final String MONTH = YearMonth.from(TODAY).toString();

    @Mock TransactionRepository transactionRepository;
    @Mock DutchPayTransactionRepository dutchPayTransactionRepository;
    @Mock SavingSuggestionRepository savingSuggestionRepository;
    @Mock SavingGoalRepository savingGoalRepository;
    @Mock UserRepository userRepository;
    SavingSuggestionService service;

    private final User user = User.builder().email("user@example.com").authProvider(AuthProvider.EMAIL).build();
    private final Category delivery = Category.builder().code("DELIVERY_DINING").name("배달/외식")
            .categoryType(CategoryType.EXPENSE).build();

    @BeforeEach
    void setUp() {
        service = new SavingSuggestionService(transactionRepository, dutchPayTransactionRepository,
                new RecurringSpendingFinder(new RecurringPaymentDetector()), savingSuggestionRepository,
                savingGoalRepository, userRepository);
        ReflectionTestUtils.setField(delivery, "id", 2L);
        ReflectionTestUtils.setField(user, "id", USER_ID);
        // 이번 달 오늘 3번, 지난달 1일 1번 (각 10,000원) → 20,000원 늘었다
        List<Transaction> history = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            history.add(spent(TODAY, 10L + i));
        }
        history.add(spent(YearMonth.from(TODAY).minusMonths(1).atDay(1), 20L));
        lenient().when(transactionRepository.findSpent(eq(USER_ID), any(), any())).thenReturn(history);
        lenient().when(dutchPayTransactionRepository.findAllByTransaction_IdIn(anyList())).thenReturn(List.of());
        lenient().when(savingSuggestionRepository.save(any(SavingSuggestion.class))).thenAnswer(inv -> {
            SavingSuggestion saved = inv.getArgument(0);
            ReflectionTestUtils.setField(saved, "id", 21L);
            return saved;
        });
    }

    private Transaction spent(LocalDate date, Long id) {
        Transaction t = Transaction.builder().occurredAt(date.atTime(20, 0)).amount(10_000)
                .direction(TransactionDirection.OUT).merchantOrPayee("배민").category(delivery)
                .source(TransactionSource.CODEF).status(TransactionStatus.CONFIRMED).build();
        ReflectionTestUtils.setField(t, "id", id);
        return t;
    }

    private SavingSuggestion saved(SuggestionStatus status) {
        SavingSuggestion suggestion = SavingSuggestion.builder().category(delivery).baseMonth(MONTH)
                .reason(SuggestionReason.INCREASED).action("이전").baseAmount(0).expectedSaving(0).status(status).build();
        ReflectionTestUtils.setField(suggestion, "id", 30L);
        ReflectionTestUtils.setField(suggestion, "user", user);
        return suggestion;
    }

    @Test
    @DisplayName("새 후보는 저장해 ID를 주고 PENDING으로 보여준다")
    void newSuggestion() {
        when(savingSuggestionRepository.findAllByUser_IdAndBaseMonth(USER_ID, MONTH)).thenReturn(List.of());

        SavingSuggestionListResponse response = service.getSuggestions(USER_ID);

        assertThat(response.suggestions()).singleElement().satisfies(item -> {
            assertThat(item.suggestionId()).isEqualTo(21L);
            assertThat(item.expectedSaving()).isEqualTo(20_000);
            assertThat(item.status()).isEqualTo(SuggestionStatus.PENDING);
        });
    }

    @Test
    @DisplayName("관심 없음으로 둔 후보도 값을 고쳐 DISMISSED로 내려 준다")
    void dismissedListed() {
        SavingSuggestion dismissed = saved(SuggestionStatus.DISMISSED);
        when(savingSuggestionRepository.findAllByUser_IdAndBaseMonth(USER_ID, MONTH)).thenReturn(List.of(dismissed));

        assertThat(service.getSuggestions(USER_ID).suggestions())
                .extracting(SavingSuggestionListResponse.Item::status).containsExactly(SuggestionStatus.DISMISSED);
        assertThat(dismissed.getExpectedSaving()).isEqualTo(20_000);
        verify(savingSuggestionRepository, never()).save(any());
    }

    @Test
    @DisplayName("진행 중인 절약 목표가 있는 카테고리는 후보로 만들지 않는다")
    void activeGoalCategorySkipped() {
        when(savingSuggestionRepository.findAllByUser_IdAndBaseMonth(USER_ID, MONTH)).thenReturn(List.of());
        when(savingGoalRepository.findAllByUser_IdAndStatusInOrderByCreatedAtDescIdDesc(eq(USER_ID), any()))
                .thenReturn(List.of(SavingGoal.builder().category(delivery).build()));

        assertThat(service.getSuggestions(USER_ID).suggestions()).isEmpty();
        verify(savingSuggestionRepository, never()).save(any());
    }

    @Test
    @DisplayName("관심 없음으로 바꾸고, 다시 PENDING으로 되돌릴 수 있다")
    void dismiss() {
        SavingSuggestion suggestion = saved(SuggestionStatus.PENDING);
        when(savingSuggestionRepository.findById(30L)).thenReturn(Optional.of(suggestion));

        assertThat(service.changeStatus(USER_ID, 30L, SuggestionStatus.DISMISSED).status())
                .isEqualTo(SuggestionStatus.DISMISSED);
        assertThat(service.changeStatus(USER_ID, 30L, SuggestionStatus.PENDING).status())
                .isEqualTo(SuggestionStatus.PENDING);
    }

    @Test
    @DisplayName("목표로 만든 후보는 바꿀 수 없다")
    void goalSetCannotChange() {
        when(savingSuggestionRepository.findById(30L)).thenReturn(Optional.of(saved(SuggestionStatus.GOAL_SET)));

        assertThatThrownBy(() -> service.changeStatus(USER_ID, 30L, SuggestionStatus.DISMISSED))
                .isInstanceOf(GeneralException.class)
                .extracting(e -> ((GeneralException) e).getCode())
                .isEqualTo(SavingSuggestionErrorCode.SAVING_SUGGESTION_GOAL_SET);
    }
}

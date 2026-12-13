package com.dothis.fintris.transaction.service;

import com.dothis.fintris.category.entity.Category;
import com.dothis.fintris.category.repository.CategoryRepository;
import com.dothis.fintris.contextquestion.service.ContextQuestionIssuer;
import com.dothis.fintris.transaction.client.ClassifyAiResponse;
import com.dothis.fintris.transaction.entity.ClassifiedBy;
import com.dothis.fintris.transaction.entity.Transaction;
import com.dothis.fintris.transaction.entity.TransactionDirection;
import com.dothis.fintris.transaction.entity.TransactionStatus;
import com.dothis.fintris.transaction.repository.TransactionRepository;
import com.dothis.fintris.user.entity.AuthProvider;
import com.dothis.fintris.user.entity.User;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ClassificationApplierTest {

    private static final Long USER_ID = 1L;
    private static final Map<String, Long> CATEGORY_IDS = Map.of("FOOD", 3L);
    private static final LocalDateTime CONFIRMED_AT = LocalDateTime.of(2026, 11, 1, 0, 0);

    @Mock TransactionRepository transactionRepository;
    @Mock CategoryRepository categoryRepository;
    @Mock ContextQuestionIssuer contextQuestionIssuer;
    @Mock BlockReflector blockReflector;
    @InjectMocks ClassificationApplier applier;

    private Transaction given(ClassifiedBy classifiedBy) {
        User user = User.builder().email("user@example.com").authProvider(AuthProvider.EMAIL).build();
        ReflectionTestUtils.setField(user, "id", USER_ID);
        Transaction transaction = Transaction.builder().user(user).occurredAt(LocalDateTime.of(2026, 12, 12, 12, 0))
                .amount(9_000L).direction(TransactionDirection.OUT).status(TransactionStatus.CONFIRMED)
                .classifiedBy(classifiedBy).build();
        ReflectionTestUtils.setField(transaction, "id", 120L);
        when(transactionRepository.findById(120L)).thenReturn(Optional.of(transaction));
        return transaction;
    }

    private static ClassifyAiResponse.Result result(String code, String status, boolean needsQuestion) {
        return new ClassifyAiResponse.Result(120L, code, new BigDecimal("0.55"), status, false, needsQuestion,
                needsQuestion ? "LOW_CONFIDENCE" : null, needsQuestion ? List.of("FOOD", "CAFE", "ETC") : List.of());
    }

    @Test
    @DisplayName("분류를 저장하고, 카테고리가 바뀌었으니 블록 반영을 다시 맞춘다")
    void appliesAndReconciles() {
        Transaction transaction = given(null);
        Category food = Category.builder().code("FOOD").name("식비").build();
        when(categoryRepository.getReferenceById(3L)).thenReturn(food);

        applier.apply(USER_ID, result("FOOD", "CONFIRMED", false), CATEGORY_IDS, CONFIRMED_AT);

        assertThat(transaction.getCategory()).isSameAs(food);
        assertThat(transaction.getClassifiedBy()).isEqualTo(ClassifiedBy.AUTO);
        assertThat(transaction.getConfidence()).isEqualByComparingTo("0.55");
        verify(blockReflector).reconcile(transaction, CONFIRMED_AT);
        verify(contextQuestionIssuer, never()).issue(any(), any(), any());
    }

    @Test
    @DisplayName("물어보자고 하면 질문을 만들고, 카테고리를 못 정했으면 확인 필요로 둔다")
    void asksWhenNeeded() {
        Transaction transaction = given(null);

        applier.apply(USER_ID, result(null, "NEEDS_REVIEW", true), CATEGORY_IDS, CONFIRMED_AT);

        assertThat(transaction.getStatus()).isEqualTo(TransactionStatus.NEEDS_REVIEW);
        assertThat(transaction.getClassifiedBy()).isEqualTo(ClassifiedBy.AUTO);
        verify(contextQuestionIssuer).issue(transaction, "LOW_CONFIDENCE", List.of("FOOD", "CAFE", "ETC"));
        verify(blockReflector, never()).reconcile(any(), any());
    }

    @Test
    @DisplayName("그 사이 사용자가 분류했으면 덮어쓰지 않는다")
    void keepsUserClassification() {
        Transaction transaction = given(ClassifiedBy.USER);

        applier.apply(USER_ID, result("FOOD", "CONFIRMED", true), CATEGORY_IDS, CONFIRMED_AT);

        assertThat(transaction.getClassifiedBy()).isEqualTo(ClassifiedBy.USER);
        verify(contextQuestionIssuer, never()).issue(any(), any(), any());
        verify(blockReflector, never()).reconcile(any(), any());
    }
}

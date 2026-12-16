package com.dothis.fintris.contextquestion.service;

import com.dothis.fintris.category.entity.Category;
import com.dothis.fintris.contextquestion.entity.ContextQuestion;
import com.dothis.fintris.contextquestion.entity.ContextRule;
import com.dothis.fintris.contextquestion.entity.QuestionType;
import com.dothis.fintris.contextquestion.entity.RuleMatch;
import com.dothis.fintris.contextquestion.repository.ContextQuestionRepository;
import com.dothis.fintris.contextquestion.repository.ContextRuleRepository;
import com.dothis.fintris.notification.entity.NotificationType;
import com.dothis.fintris.notification.service.NotificationService;
import com.dothis.fintris.transaction.entity.ClassifiedBy;
import com.dothis.fintris.transaction.entity.Transaction;
import com.dothis.fintris.transaction.entity.TransactionDirection;
import com.dothis.fintris.transaction.entity.TransactionSource;
import com.dothis.fintris.user.entity.AuthProvider;
import com.dothis.fintris.user.entity.User;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ContextQuestionIssuerTest {

    private static final Long USER_ID = 1L;
    private static final List<String> OPTIONS = List.of("LIVING", "FOOD", "ETC");

    @Mock ContextQuestionRepository contextQuestionRepository;
    @Mock ContextRuleRepository contextRuleRepository;
    @Mock NotificationService notificationService;
    @InjectMocks ContextQuestionIssuer issuer;

    private final User user = user();

    private static User user() {
        User user = User.builder().email("user@example.com").authProvider(AuthProvider.EMAIL).build();
        ReflectionTestUtils.setField(user, "id", USER_ID);
        return user;
    }

    private Transaction transaction(LocalDateTime occurredAt) {
        Transaction transaction = Transaction.builder().user(user).occurredAt(occurredAt).amount(38_000L)
                .direction(TransactionDirection.OUT).merchantOrPayee("네이버페이").source(TransactionSource.CODEF).build();
        ReflectionTestUtils.setField(transaction, "id", 120L);
        return transaction;
    }

    private static LocalDateTime now() {
        return LocalDateTime.now(ZoneId.of("Asia/Seoul"));
    }

    @Test
    @DisplayName("물어볼 거래면 질문을 만들고 질문 알림을 남긴다")
    void asks() {
        Transaction transaction = transaction(now().minusHours(3));
        when(contextQuestionRepository.save(any())).thenAnswer(invocation -> {
            ContextQuestion question = invocation.getArgument(0);
            ReflectionTestUtils.setField(question, "id", 56L);
            return question;
        });

        assertThat(issuer.issue(transaction, "UNKNOWN_ITEM", OPTIONS)).isEqualTo(ContextQuestionIssuer.Outcome.ASKED);

        verify(notificationService).notify(eq(user), eq(NotificationType.CONTEXT_QUESTION), anyString(),
                eq(ContextQuestionText.PENDING_SUB_TEXT), eq(56L));
    }

    @Test
    @DisplayName("저장된 규칙이 맞으면 묻지 않고 규칙의 카테고리로 분류한다")
    void appliesRule() {
        Transaction transaction = transaction(now().minusHours(3));
        Category living = Category.builder().code("LIVING").name("생활/생필품").build();
        ContextRule rule = ContextRule.builder().user(user).questionType(QuestionType.UNKNOWN_ITEM)
                .match(RuleMatch.of(QuestionType.UNKNOWN_ITEM, transaction)).category(living).build();
        when(contextRuleRepository.findAllByUser_IdAndQuestionType(USER_ID, QuestionType.UNKNOWN_ITEM))
                .thenReturn(List.of(rule));

        assertThat(issuer.issue(transaction, "UNKNOWN_ITEM", OPTIONS))
                .isEqualTo(ContextQuestionIssuer.Outcome.RULE_APPLIED);

        assertThat(transaction.getCategory()).isSameAs(living);
        assertThat(transaction.getClassifiedBy()).isEqualTo(ClassifiedBy.RULE);
        verify(contextQuestionRepository, never()).save(any());
        verify(notificationService, never()).notify(any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("하루가 지난 거래(첫 연동의 지난 거래 등)도 질문은 만들고 알림은 남기지 않는다")
    void asksOldTransactionWithoutNotification() {
        Transaction transaction = transaction(now().minusDays(20));
        when(contextQuestionRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

        assertThat(issuer.issue(transaction, "UNKNOWN_ITEM", OPTIONS)).isEqualTo(ContextQuestionIssuer.Outcome.ASKED);

        verify(contextQuestionRepository).save(any());
        verify(notificationService, never()).notify(any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("이미 질문이 있는 거래나 모르는 질문 종류는 묻지 않는다")
    void skipsDuplicateAndUnknownType() {
        Transaction transaction = transaction(now().minusHours(3));
        when(contextQuestionRepository.existsByTransaction_Id(anyLong())).thenReturn(true);

        assertThat(issuer.issue(transaction, "UNKNOWN_ITEM", OPTIONS)).isEqualTo(ContextQuestionIssuer.Outcome.SKIPPED);
        assertThat(issuer.issue(transaction, "SOMETHING_NEW", OPTIONS)).isEqualTo(ContextQuestionIssuer.Outcome.SKIPPED);

        verify(contextQuestionRepository, never()).save(any());
    }
}

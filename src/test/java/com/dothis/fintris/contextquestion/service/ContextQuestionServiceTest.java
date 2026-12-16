package com.dothis.fintris.contextquestion.service;

import com.dothis.fintris.category.entity.Category;
import com.dothis.fintris.category.entity.CategoryType;
import com.dothis.fintris.category.repository.CategoryRepository;
import com.dothis.fintris.contextquestion.code.ContextQuestionErrorCode;
import com.dothis.fintris.contextquestion.dto.ContextAnswerResponse;
import com.dothis.fintris.contextquestion.dto.ContextQuestionResponse;
import com.dothis.fintris.contextquestion.entity.ContextQuestion;
import com.dothis.fintris.contextquestion.entity.QuestionStatus;
import com.dothis.fintris.contextquestion.entity.QuestionType;
import com.dothis.fintris.contextquestion.entity.ContextRule;
import com.dothis.fintris.contextquestion.entity.RuleMatch;
import com.dothis.fintris.contextquestion.repository.ContextQuestionRepository;
import com.dothis.fintris.contextquestion.repository.ContextRuleRepository;
import com.dothis.fintris.dutchpay.entity.DutchPay;
import com.dothis.fintris.dutchpay.entity.DutchPayTransaction;
import com.dothis.fintris.dutchpay.repository.DutchPayTransactionRepository;
import com.dothis.fintris.global.exception.GeneralException;
import com.dothis.fintris.transaction.entity.ClassifiedBy;
import com.dothis.fintris.transaction.entity.Transaction;
import com.dothis.fintris.transaction.entity.TransactionDirection;
import com.dothis.fintris.transaction.entity.TransactionSource;
import com.dothis.fintris.transaction.entity.TransactionStatus;
import com.dothis.fintris.transaction.service.BlockReflector;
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
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ContextQuestionServiceTest {

    private static final Long USER_ID = 1L;
    private static final Long QUESTION_ID = 56L;

    @Mock ContextQuestionRepository contextQuestionRepository;
    @Mock ContextRuleRepository contextRuleRepository;
    @Mock CategoryRepository categoryRepository;
    @Mock BlockReflector blockReflector;
    @Mock DutchPayTransactionRepository dutchPayTransactionRepository;
    @InjectMocks ContextQuestionService service;

    private User user(Long id) {
        User user = User.builder().email("user@example.com").authProvider(AuthProvider.EMAIL).build();
        ReflectionTestUtils.setField(user, "id", id);
        return user;
    }

    private Transaction transaction(TransactionStatus status) {
        Transaction transaction = Transaction.builder().user(user(USER_ID))
                .occurredAt(LocalDateTime.of(2026, 10, 13, 23, 10)).amount(23_000L)
                .direction(TransactionDirection.OUT).merchantOrPayee("배달의민족")
                .source(TransactionSource.CODEF).status(status).build();
        ReflectionTestUtils.setField(transaction, "id", 120L);
        return transaction;
    }

    private ContextQuestion given(Long ownerId, QuestionType type, List<String> options, Transaction transaction) {
        ContextQuestion question = ContextQuestion.builder().user(user(ownerId)).transaction(transaction)
                .type(type).options(options).build();
        ReflectionTestUtils.setField(question, "id", QUESTION_ID);
        when(contextQuestionRepository.findByIdForUpdate(QUESTION_ID)).thenReturn(Optional.of(question));
        return question;
    }

    private Category living() {
        Category category = Category.builder().code("LIVING").name("생활/생필품")
                .categoryType(CategoryType.EXPENSE).displayOrder(7).build();
        ReflectionTestUtils.setField(category, "id", 7L);
        return category;
    }

    private ContextQuestionErrorCode errorOf(Runnable call) {
        try {
            call.run();
        } catch (GeneralException e) {
            return (ContextQuestionErrorCode) e.getCode();
        }
        throw new AssertionError("예외가 나지 않았다");
    }

    @Test
    @DisplayName("카테고리를 고르면 사용자 분류로 확정하고 블록 반영을 다시 맞춘다")
    void answerCategory() {
        Transaction transaction = transaction(TransactionStatus.NEEDS_REVIEW);
        ContextQuestion question = given(USER_ID, QuestionType.UNKNOWN_ITEM,
                List.of("LIVING", "FOOD", "SHOPPING", "ETC", "DUTCH_PAY"), transaction);
        when(categoryRepository.findByCode("LIVING")).thenReturn(Optional.of(living()));
        when(blockReflector.blocksConfirmedAt(USER_ID)).thenReturn(Optional.empty());

        ContextAnswerResponse response = service.answer(USER_ID, QUESTION_ID, "LIVING");

        assertThat(transaction.getCategory().getCode()).isEqualTo("LIVING");
        assertThat(transaction.getClassifiedBy()).isEqualTo(ClassifiedBy.USER);
        assertThat(transaction.getStatus()).isEqualTo(TransactionStatus.CONFIRMED);
        assertThat(question.getStatus()).isEqualTo(QuestionStatus.ANSWERED);
        assertThat(question.getAnswerTag()).isEqualTo("LIVING");
        assertThat(response.resultText()).isEqualTo("생활/생필품으로 바꿨어요");
        assertThat(response.suggestRule()).isNull();
        verify(blockReflector).reconcile(transaction, null);
    }

    private ContextQuestion answeredBefore(QuestionType type, String tag, LocalDateTime occurredAt) {
        Transaction transaction = Transaction.builder().user(user(USER_ID)).occurredAt(occurredAt).amount(18_000L)
                .direction(TransactionDirection.OUT).merchantOrPayee("배달의민족")
                .source(TransactionSource.CODEF).status(TransactionStatus.CONFIRMED).build();
        ContextQuestion question = ContextQuestion.builder().user(user(USER_ID)).transaction(transaction)
                .type(type).options(List.of(tag)).build();
        question.answer(tag, occurredAt.plusHours(1));
        return question;
    }

    @Test
    @DisplayName("같은 가맹점·시간대에 같은 답이 두 번째면 규칙 저장을 권한다")
    void suggestRuleOnSecondSameAnswer() {
        given(USER_ID, QuestionType.LATE_NIGHT_FOOD, List.of("야근", "약속", "그냥"), transaction(TransactionStatus.CONFIRMED));
        when(contextQuestionRepository.findAllByUser_IdAndTypeAndAnswerTagAndIdNot(
                USER_ID, QuestionType.LATE_NIGHT_FOOD, "야근", QUESTION_ID))
                .thenReturn(List.of(answeredBefore(QuestionType.LATE_NIGHT_FOOD, "야근", LocalDateTime.of(2026, 10, 6, 22, 40))));

        ContextAnswerResponse response = service.answer(USER_ID, QUESTION_ID, "야근");

        assertThat(response.suggestRule().message())
                .isEqualTo("지난번에도 이 시간대 배달의민족을 야근으로 답했어요. 다음부터 묻지 않고 자동으로 적용할까요?");
    }

    @Test
    @DisplayName("전에 같은 답을 했어도 시간대가 다르면 권하지 않는다")
    void noSuggestRuleOnDifferentTimeSlot() {
        given(USER_ID, QuestionType.LATE_NIGHT_FOOD, List.of("야근"), transaction(TransactionStatus.CONFIRMED));
        when(contextQuestionRepository.findAllByUser_IdAndTypeAndAnswerTagAndIdNot(
                USER_ID, QuestionType.LATE_NIGHT_FOOD, "야근", QUESTION_ID))
                .thenReturn(List.of(answeredBefore(QuestionType.LATE_NIGHT_FOOD, "야근", LocalDateTime.of(2026, 10, 6, 12, 0))));

        assertThat(service.answer(USER_ID, QUESTION_ID, "야근").suggestRule()).isNull();
    }

    @Test
    @DisplayName("이미 같은 규칙이 있으면 다시 권하지 않는다")
    void noSuggestRuleWhenRuleExists() {
        Transaction transaction = transaction(TransactionStatus.CONFIRMED);
        given(USER_ID, QuestionType.LATE_NIGHT_FOOD, List.of("야근"), transaction);
        ContextRule rule = ContextRule.builder().user(user(USER_ID)).questionType(QuestionType.LATE_NIGHT_FOOD)
                .match(RuleMatch.of(QuestionType.LATE_NIGHT_FOOD, transaction)).tag("야근").build();
        when(contextRuleRepository.findAllByUser_IdAndQuestionType(USER_ID, QuestionType.LATE_NIGHT_FOOD))
                .thenReturn(List.of(rule));

        assertThat(service.answer(USER_ID, QUESTION_ID, "야근").suggestRule()).isNull();
        verify(contextQuestionRepository, never()).findAllByUser_IdAndTypeAndAnswerTagAndIdNot(any(), any(), any(), any());
    }

    @Test
    @DisplayName("야간 배달 질문은 카테고리를 건드리지 않고 답만 거래에 남긴다")
    void answerLateNightFood() {
        Transaction transaction = transaction(TransactionStatus.CONFIRMED);
        ContextQuestion question = given(USER_ID, QuestionType.LATE_NIGHT_FOOD, List.of("야근", "약속", "그냥"), transaction);

        ContextAnswerResponse response = service.answer(USER_ID, QUESTION_ID, "야근");

        assertThat(transaction.getContextTag()).isEqualTo("야근");
        assertThat(transaction.getCategory()).isNull();
        assertThat(question.getStatus()).isEqualTo(QuestionStatus.ANSWERED);
        assertThat(response.resultText()).isEqualTo(ContextQuestionText.CONTEXT_SAVED);
        verify(blockReflector, never()).reconcile(any(), any());
    }

    @Test
    @DisplayName("더치페이로 답하면 카테고리를 바꾸지 않고 더치페이로 묶도록 안내한다")
    void answerDutchPay() {
        Transaction transaction = transaction(TransactionStatus.NEEDS_REVIEW);
        ContextQuestion question = given(USER_ID, QuestionType.UNKNOWN_ITEM,
                List.of("LIVING", "FOOD", "SHOPPING", "ETC", "DUTCH_PAY"), transaction);

        ContextAnswerResponse response = service.answer(USER_ID, QUESTION_ID, "DUTCH_PAY");

        assertThat(transaction.getCategory()).isNull();
        assertThat(question.getStatus()).isEqualTo(QuestionStatus.ANSWERED);
        assertThat(response.tag()).isEqualTo("DUTCH_PAY");
        assertThat(response.resultText()).isEqualTo(ContextQuestionText.DUTCH_PAY_NEXT);
        assertThat(response.suggestRule()).isNull();
        verify(blockReflector, never()).reconcile(any(), any());
    }

    @Test
    @DisplayName("더치페이에 묶인 거래면 답변 응답의 거래에도 더치페이 표시를 준다")
    void answerShowsDutchPayLink() {
        Transaction transaction = transaction(TransactionStatus.CONFIRMED);
        given(USER_ID, QuestionType.LATE_NIGHT_FOOD, List.of("야근", "약속", "그냥"), transaction);
        DutchPay dutchPay = DutchPay.builder().user(user(USER_ID)).build();
        ReflectionTestUtils.setField(dutchPay, "id", 7L);
        when(dutchPayTransactionRepository.findByTransaction_Id(120L)).thenReturn(Optional.of(
                DutchPayTransaction.builder().dutchPay(dutchPay).transaction(transaction).myShare(15_000L).build()));

        ContextAnswerResponse response = service.answer(USER_ID, QUESTION_ID, "야근");

        assertThat(response.transaction().dutchPay().dutchPayId()).isEqualTo(7L);
        assertThat(response.transaction().dutchPay().myShare()).isEqualTo(15_000L);
    }

    @Test
    @DisplayName("선택지 이름은 카테고리 이름, 더치페이는 정해 둔 문구로 준다")
    void optionLabels() {
        ContextQuestion question = ContextQuestion.builder().user(user(USER_ID))
                .transaction(transaction(TransactionStatus.NEEDS_REVIEW)).type(QuestionType.UNKNOWN_ITEM)
                .options(List.of("LIVING", "DUTCH_PAY")).build();
        when(contextQuestionRepository.findAllByUser_IdAndStatusInOrderByTransaction_OccurredAtDesc(
                USER_ID, List.of(QuestionStatus.ANSWERED))).thenReturn(List.of(question));
        when(categoryRepository.findAllByOrderByDisplayOrderAsc()).thenReturn(List.of(living()));

        List<ContextQuestionResponse.Option> options =
                service.getQuestions(USER_ID, QuestionStatus.ANSWERED).getFirst().options();

        assertThat(options).containsExactly(new ContextQuestionResponse.Option("LIVING", "생활/생필품"),
                new ContextQuestionResponse.Option("DUTCH_PAY", "나눠서 냄 (더치페이)"));
    }

    @Test
    @DisplayName("답하지 않은 질문 목록은 만든 지 30일 안 된 것만 찾는다")
    void pendingListWithinSevenDays() {
        LocalDateTime before = LocalDateTime.now().minusDays(ContextQuestion.ANSWER_DAYS);

        assertThat(service.getQuestions(USER_ID, QuestionStatus.PENDING)).isEmpty();

        verify(contextQuestionRepository).findAllByUser_IdAndStatusInAndCreatedAtAfterOrderByTransaction_OccurredAtDesc(
                eq(USER_ID), eq(QuestionStatus.OPEN), argThat(since -> !since.isBefore(before)));
    }

    @Test
    @DisplayName("만든 지 30일이 지난 질문에 답하면 409, 30일 안이면 답할 수 있다")
    void answerExpired() {
        Transaction transaction = transaction(TransactionStatus.CONFIRMED);
        ContextQuestion question = given(USER_ID, QuestionType.LATE_NIGHT_FOOD, List.of("야근", "약속", "그냥"), transaction);
        ReflectionTestUtils.setField(question, "createdAt", LocalDateTime.now().minusDays(ContextQuestion.ANSWER_DAYS + 1));

        assertThat(errorOf(() -> service.answer(USER_ID, QUESTION_ID, "야근")))
                .isEqualTo(ContextQuestionErrorCode.CONTEXT_QUESTION_CLOSED);

        ReflectionTestUtils.setField(question, "createdAt", LocalDateTime.now().minusDays(ContextQuestion.ANSWER_DAYS - 1));
        assertThat(service.answer(USER_ID, QUESTION_ID, "야근").tag()).isEqualTo("야근");
    }

    @Test
    @DisplayName("선택지에 없는 답이면 400")
    void answerInvalidOption() {
        given(USER_ID, QuestionType.UNKNOWN_ITEM, List.of("LIVING", "ETC"), transaction(TransactionStatus.NEEDS_REVIEW));

        assertThat(errorOf(() -> service.answer(USER_ID, QUESTION_ID, "CAFE")))
                .isEqualTo(ContextQuestionErrorCode.CONTEXT_QUESTION_INVALID_OPTION);
    }

    @Test
    @DisplayName("이미 답한 질문이면 409")
    void answerClosed() {
        ContextQuestion question = given(USER_ID, QuestionType.UNKNOWN_ITEM, List.of("LIVING"),
                transaction(TransactionStatus.CONFIRMED));
        question.answer("LIVING", LocalDateTime.of(2026, 10, 14, 9, 0));

        assertThat(errorOf(() -> service.answer(USER_ID, QUESTION_ID, "LIVING")))
                .isEqualTo(ContextQuestionErrorCode.CONTEXT_QUESTION_CLOSED);
    }

    @Test
    @DisplayName("다른 사용자의 질문이면 403")
    void answerForbidden() {
        given(2L, QuestionType.UNKNOWN_ITEM, List.of("LIVING"), transaction(TransactionStatus.NEEDS_REVIEW));

        assertThat(errorOf(() -> service.answer(USER_ID, QUESTION_ID, "LIVING")))
                .isEqualTo(ContextQuestionErrorCode.CONTEXT_QUESTION_FORBIDDEN);
    }

    @Test
    @DisplayName("없는 질문이면 404")
    void answerNotFound() {
        when(contextQuestionRepository.findByIdForUpdate(QUESTION_ID)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.answer(USER_ID, QUESTION_ID, "LIVING"))
                .isInstanceOf(GeneralException.class)
                .extracting(e -> ((GeneralException) e).getCode())
                .isEqualTo(ContextQuestionErrorCode.CONTEXT_QUESTION_NOT_FOUND);
    }
}

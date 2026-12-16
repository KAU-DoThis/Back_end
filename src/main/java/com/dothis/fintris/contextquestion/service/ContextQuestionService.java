package com.dothis.fintris.contextquestion.service;

import com.dothis.fintris.block.entity.Block;
import com.dothis.fintris.category.entity.Category;
import com.dothis.fintris.category.repository.CategoryRepository;
import com.dothis.fintris.contextquestion.code.ContextQuestionErrorCode;
import com.dothis.fintris.contextquestion.dto.ContextAnswerResponse;
import com.dothis.fintris.contextquestion.dto.ContextAnswerResponse.SuggestRule;
import com.dothis.fintris.contextquestion.dto.ContextQuestionResponse;
import com.dothis.fintris.contextquestion.dto.ContextQuestionResponse.Option;
import com.dothis.fintris.contextquestion.entity.ContextQuestion;
import com.dothis.fintris.contextquestion.entity.QuestionStatus;
import com.dothis.fintris.contextquestion.entity.QuestionType;
import com.dothis.fintris.contextquestion.entity.RuleMatch;
import com.dothis.fintris.contextquestion.repository.ContextQuestionRepository;
import com.dothis.fintris.contextquestion.repository.ContextRuleRepository;
import com.dothis.fintris.dutchpay.repository.DutchPayTransactionRepository;
import com.dothis.fintris.global.exception.GeneralException;
import com.dothis.fintris.transaction.dto.TransactionResponse;
import com.dothis.fintris.transaction.entity.Transaction;
import com.dothis.fintris.transaction.service.BlockReflector;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class ContextQuestionService {

    private static final ZoneId KST = ZoneId.of("Asia/Seoul");
    private static final String FREE_TEXT_NOTICE = "적은 내용은 분류에만 쓰고 저장하지 않아요";

    static final String DUTCH_PAY = "DUTCH_PAY";
    static final String DUTCH_PAY_LABEL = "나눠서 냄 (더치페이)";

    private final ContextQuestionRepository contextQuestionRepository;
    private final ContextRuleRepository contextRuleRepository;
    private final CategoryRepository categoryRepository;
    private final BlockReflector blockReflector;
    private final DutchPayTransactionRepository dutchPayTransactionRepository;

    // PENDING은 "아직 답하지 않은 질문"이라 푸시를 보낸 것(SENT)도 함께 주고, 30일이 지나 답할 수 없는 질문은 뺀다
    public List<ContextQuestionResponse> getQuestions(Long userId, QuestionStatus status) {
        List<ContextQuestion> questions = status == QuestionStatus.PENDING
                ? contextQuestionRepository.findAllByUser_IdAndStatusInAndCreatedAtAfterOrderByTransaction_OccurredAtDesc(
                        userId, QuestionStatus.OPEN, ContextQuestion.answerableSince(LocalDateTime.now()))
                : contextQuestionRepository.findAllByUser_IdAndStatusInOrderByTransaction_OccurredAtDesc(
                        userId, List.of(status));
        if (questions.isEmpty()) {
            return List.of();
        }
        Map<String, String> categoryNames = categoryRepository.findAllByOrderByDisplayOrderAsc().stream()
                .collect(Collectors.toMap(Category::getCode, Category::getName));
        LocalDate today = LocalDate.now(KST);
        return questions.stream()
                .map(question -> toResponse(question, categoryNames, today))
                .toList();
    }

    // 야간 배달 답은 맥락만 남기고, 나머지는 고른 카테고리로 확정한 뒤 블록 반영을 다시 맞춘다
    // 더치페이 답은 카테고리를 바꾸지 않는다. 이체 카테고리로 바꾸면 내 몫까지 소비에서 빠지기 때문이다.
    // 앱은 tag가 DUTCH_PAY면 더치페이 만들기로 이어 주고, 묶은 뒤 내 몫만 소비로 센다 (N-06)
    @Transactional
    public ContextAnswerResponse answer(Long userId, Long questionId, String tag) {
        ContextQuestion question = contextQuestionRepository.findByIdForUpdate(questionId)
                .orElseThrow(() -> GeneralException.of(ContextQuestionErrorCode.CONTEXT_QUESTION_NOT_FOUND));
        if (!question.isOwnedBy(userId)) {
            throw GeneralException.of(ContextQuestionErrorCode.CONTEXT_QUESTION_FORBIDDEN);
        }
        if (!question.isAnswerableAt(LocalDateTime.now())) {
            throw GeneralException.of(ContextQuestionErrorCode.CONTEXT_QUESTION_CLOSED);
        }
        if (!question.getOptions().contains(tag)) {
            throw GeneralException.of(ContextQuestionErrorCode.CONTEXT_QUESTION_INVALID_OPTION);
        }

        Transaction transaction = question.getTransaction();
        String resultText;
        String answerLabel = tag;
        if (question.getType() == QuestionType.LATE_NIGHT_FOOD) {
            transaction.tagContext(tag);
            resultText = ContextQuestionText.CONTEXT_SAVED;
        } else if (DUTCH_PAY.equals(tag)) {
            question.answer(tag, LocalDateTime.now(KST));
            return new ContextAnswerResponse(question.getId(), tag, ContextQuestionText.DUTCH_PAY_NEXT,
                    toResponse(transaction), null);
        } else {
            // 선택지는 AI가 준 카테고리 코드라 없으면 시드와 AI 사전이 어긋난 것이다
            Category category = categoryRepository.findByCode(tag)
                    .orElseThrow(() -> GeneralException.of(ContextQuestionErrorCode.CONTEXT_QUESTION_INVALID_OPTION));
            Block before = transaction.getBlock();
            transaction.changeCategoryByUser(category);
            transaction.confirmReview();
            blockReflector.reconcile(transaction, blockReflector.blocksConfirmedAt(userId).orElse(null));
            resultText = ContextQuestionText.categoryChanged(category.getName(), before, transaction.getBlock());
            answerLabel = category.getName();
        }
        question.answer(tag, LocalDateTime.now(KST));
        return new ContextAnswerResponse(question.getId(), tag, resultText, toResponse(transaction),
                suggestRule(userId, question, answerLabel));
    }

    // 거래 목록·블록 상세처럼 더치페이에 묶인 거래면 그 표시를 같이 준다
    private TransactionResponse toResponse(Transaction transaction) {
        return TransactionResponse.from(transaction,
                dutchPayTransactionRepository.findByTransaction_Id(transaction.getId()).orElse(null));
    }

    // 같은 가맹점·시간대(개인 송금은 받는 사람)에 같은 답이 2번째면 규칙 저장을 권한다. 이미 규칙이 있으면 묻지 않는다
    private SuggestRule suggestRule(Long userId, ContextQuestion question, String answerLabel) {
        RuleMatch match = RuleMatch.of(question.getType(), question.getTransaction());
        if (match == null) {
            return null;
        }
        boolean hasRule = contextRuleRepository.findAllByUser_IdAndQuestionType(userId, question.getType()).stream()
                .anyMatch(rule -> match.equals(rule.getMatch()));
        if (hasRule) {
            return null;
        }
        boolean answeredBefore = contextQuestionRepository.findAllByUser_IdAndTypeAndAnswerTagAndIdNot(
                        userId, question.getType(), question.getAnswerTag(), question.getId()).stream()
                .anyMatch(previous -> match.equals(RuleMatch.of(previous.getType(), previous.getTransaction())));
        return answeredBefore ? new SuggestRule(ContextQuestionText.suggestRule(match, answerLabel)) : null;
    }

    private ContextQuestionResponse toResponse(ContextQuestion question, Map<String, String> categoryNames,
                                               LocalDate today) {
        // 더치페이는 정해 둔 문구로, 카테고리 코드가 아닌 선택지(야간 배달 답)는 값 그대로 보여준다
        List<Option> options = question.getOptions().stream()
                .map(tag -> new Option(tag, DUTCH_PAY.equals(tag) ? DUTCH_PAY_LABEL : categoryNames.getOrDefault(tag, tag)))
                .toList();
        return new ContextQuestionResponse(
                question.getId(),
                question.getTransaction().getId(),
                question.getType(),
                question.getStatus(),
                ContextQuestionText.text(question.getType(), question.getTransaction(), today),
                ContextQuestionText.meta(question.getTransaction()),
                options,
                false,
                FREE_TEXT_NOTICE
        );
    }
}

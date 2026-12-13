package com.dothis.fintris.contextquestion.service;

import com.dothis.fintris.category.entity.Category;
import com.dothis.fintris.category.repository.CategoryRepository;
import com.dothis.fintris.contextquestion.code.ContextQuestionErrorCode;
import com.dothis.fintris.contextquestion.code.ContextRuleErrorCode;
import com.dothis.fintris.contextquestion.dto.ContextRuleResponse;
import com.dothis.fintris.contextquestion.entity.ContextQuestion;
import com.dothis.fintris.contextquestion.entity.ContextRule;
import com.dothis.fintris.contextquestion.entity.QuestionStatus;
import com.dothis.fintris.contextquestion.entity.QuestionType;
import com.dothis.fintris.contextquestion.entity.RuleMatch;
import com.dothis.fintris.contextquestion.repository.ContextQuestionRepository;
import com.dothis.fintris.contextquestion.repository.ContextRuleRepository;
import com.dothis.fintris.global.exception.GeneralException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

// "다음부터 묻지 않기" 규칙 저장·목록·삭제 (F-15)
// 맞는 규칙이 있으면 질문을 만드는 쪽(ContextQuestionIssuer)이 질문 대신 규칙의 답을 바로 적용한다
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class ContextRuleService {

    private final ContextRuleRepository contextRuleRepository;
    private final ContextQuestionRepository contextQuestionRepository;
    private final CategoryRepository categoryRepository;

    @Transactional
    public ContextRuleResponse create(Long userId, Long questionId) {
        // 잠금을 맨 먼저 건다. MySQL(REPEATABLE READ)은 첫 조회 때 스냅샷이 정해져서, 잠금보다 먼저 조회하면
        // 잠금을 기다린 뒤에도 앞 요청이 저장한 규칙이 안 보인다
        contextRuleRepository.lockUser(userId);
        ContextQuestion question = contextQuestionRepository.findById(questionId)
                .orElseThrow(() -> GeneralException.of(ContextQuestionErrorCode.CONTEXT_QUESTION_NOT_FOUND));
        if (!question.isOwnedBy(userId)) {
            throw GeneralException.of(ContextQuestionErrorCode.CONTEXT_QUESTION_FORBIDDEN);
        }
        if (question.getStatus() != QuestionStatus.ANSWERED) {
            throw GeneralException.of(ContextRuleErrorCode.CONTEXT_RULE_NOT_ANSWERED);
        }
        // 더치페이로 답한 질문은 카테고리를 바꾸지 않아서 자동으로 적용할 답이 없다
        if (ContextQuestionService.DUTCH_PAY.equals(question.getAnswerTag())) {
            throw GeneralException.of(ContextRuleErrorCode.CONTEXT_RULE_DUTCH_PAY);
        }
        RuleMatch match = RuleMatch.of(question.getType(), question.getTransaction());
        if (match == null) {
            throw GeneralException.of(ContextRuleErrorCode.CONTEXT_RULE_NO_MATCH);
        }
        boolean duplicate = contextRuleRepository.findAllByUser_IdAndQuestionType(userId, question.getType()).stream()
                .anyMatch(rule -> match.equals(rule.getMatch()));
        if (duplicate) {
            throw GeneralException.of(ContextRuleErrorCode.CONTEXT_RULE_DUPLICATE);
        }

        // 거래 카테고리는 나중에 바뀔 수 있어서 질문에서 고른 답의 카테고리를 저장한다
        boolean lateNight = question.getType() == QuestionType.LATE_NIGHT_FOOD;
        Category category = lateNight ? null : categoryRepository.findByCode(question.getAnswerTag())
                .orElseThrow(() -> GeneralException.of(ContextQuestionErrorCode.CONTEXT_QUESTION_INVALID_OPTION));
        ContextRule rule = contextRuleRepository.save(ContextRule.builder()
                .user(question.getUser())
                .questionType(question.getType())
                .match(match)
                .category(category)
                .tag(lateNight ? question.getAnswerTag() : null)
                .build());
        return ContextRuleResponse.from(rule);
    }

    public List<ContextRuleResponse> getRules(Long userId) {
        return contextRuleRepository.findAllByUser_IdOrderByCreatedAtDesc(userId).stream()
                .map(ContextRuleResponse::from)
                .toList();
    }

    @Transactional
    public void delete(Long userId, Long ruleId) {
        ContextRule rule = contextRuleRepository.findById(ruleId)
                .orElseThrow(() -> GeneralException.of(ContextRuleErrorCode.CONTEXT_RULE_NOT_FOUND));
        if (!rule.isOwnedBy(userId)) {
            throw GeneralException.of(ContextRuleErrorCode.CONTEXT_RULE_FORBIDDEN);
        }
        contextRuleRepository.delete(rule);
    }
}

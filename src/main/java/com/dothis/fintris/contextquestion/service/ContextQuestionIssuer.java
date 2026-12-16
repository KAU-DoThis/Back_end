package com.dothis.fintris.contextquestion.service;

import com.dothis.fintris.contextquestion.entity.ContextQuestion;
import com.dothis.fintris.contextquestion.entity.ContextRule;
import com.dothis.fintris.contextquestion.entity.QuestionType;
import com.dothis.fintris.contextquestion.entity.RuleMatch;
import com.dothis.fintris.contextquestion.repository.ContextQuestionRepository;
import com.dothis.fintris.contextquestion.repository.ContextRuleRepository;
import com.dothis.fintris.notification.entity.NotificationType;
import com.dothis.fintris.notification.service.NotificationService;
import com.dothis.fintris.transaction.entity.Transaction;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;

// AI가 물어보자고 한 거래에 맥락 질문을 만들고, 최근 거래면 알림을 남긴다 (F-15)
// 저장된 "묻지 않기" 규칙이 맞으면 질문 대신 규칙의 답을 바로 적용한다
// 하루 3건·받지 않는 시간은 푸시 쪽(PushPolicy)이 정하고, 질문과 알림함 기록은 그대로 남긴다
@Slf4j
@Service
@RequiredArgsConstructor
public class ContextQuestionIssuer {

    private static final ZoneId KST = ZoneId.of("Asia/Seoul");
    // 이보다 오래된 거래(첫 연동의 지난 거래 등)는 질문만 만들고 알림은 남기지 않는다. 한꺼번에 수십 개가 쌓이지 않게
    static final Duration NOTIFY_WITHIN = Duration.ofDays(1);

    private final ContextQuestionRepository contextQuestionRepository;
    private final ContextRuleRepository contextRuleRepository;
    private final NotificationService notificationService;

    public enum Outcome {
        ASKED,        // 질문을 만들었다
        RULE_APPLIED, // 규칙의 답을 적용했다
        SKIPPED       // 묻지 않았다
    }

    // 분류를 저장하는 트랜잭션 안에서 부른다
    @Transactional
    public Outcome issue(Transaction transaction, String questionType, List<String> options) {
        QuestionType type = parse(questionType);
        if (type == null || options == null || options.isEmpty()) {
            return Outcome.SKIPPED;
        }
        if (contextQuestionRepository.existsByTransaction_Id(transaction.getId())) {
            return Outcome.SKIPPED;
        }
        Optional<ContextRule> rule = matchingRule(transaction, type);
        if (rule.isPresent()) {
            apply(transaction, rule.get());
            return Outcome.RULE_APPLIED;
        }
        ContextQuestion question = contextQuestionRepository.save(ContextQuestion.builder()
                .user(transaction.getUser())
                .transaction(transaction)
                .type(type)
                .options(List.copyOf(options))
                .build());
        if (!transaction.getOccurredAt().isBefore(LocalDateTime.now(KST).minus(NOTIFY_WITHIN))) {
            notificationService.notify(transaction.getUser(), NotificationType.CONTEXT_QUESTION,
                    ContextQuestionText.text(type, transaction, LocalDate.now(KST)),
                    ContextQuestionText.PENDING_SUB_TEXT, question.getId());
        }
        return Outcome.ASKED;
    }

    private Optional<ContextRule> matchingRule(Transaction transaction, QuestionType type) {
        RuleMatch match = RuleMatch.of(type, transaction);
        if (match == null) {
            return Optional.empty();
        }
        return contextRuleRepository.findAllByUser_IdAndQuestionType(transaction.getUser().getId(), type).stream()
                .filter(rule -> match.equals(rule.getMatch()))
                .findFirst();
    }

    // 야간 배달 규칙은 맥락만 남기고, 나머지는 규칙의 카테고리로 분류한다
    private static void apply(Transaction transaction, ContextRule rule) {
        if (rule.getQuestionType() == QuestionType.LATE_NIGHT_FOOD) {
            transaction.tagContext(rule.getTag());
        } else if (rule.getCategory() != null) {
            transaction.applyRule(rule.getCategory());
        }
    }

    private static QuestionType parse(String questionType) {
        if (questionType == null) {
            return null;
        }
        try {
            return QuestionType.valueOf(questionType);
        } catch (IllegalArgumentException e) {
            log.warn("모르는 질문 종류라 묻지 않습니다. questionType={}", questionType);
            return null;
        }
    }
}

package com.dothis.fintris.transaction.service;

import com.dothis.fintris.category.entity.Category;
import com.dothis.fintris.category.repository.CategoryRepository;
import com.dothis.fintris.contextquestion.service.ContextQuestionIssuer;
import com.dothis.fintris.transaction.client.ClassifyAiResponse;
import com.dothis.fintris.transaction.entity.Transaction;
import com.dothis.fintris.transaction.entity.TransactionStatus;
import com.dothis.fintris.transaction.repository.TransactionRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Map;
import java.util.Objects;

// AI 분류 결과 한 건을 저장한다. 거래 하나가 한 트랜잭션이라 블록 충돌이 나면 그 거래만 다시 시도한다
@Slf4j
@Service
@RequiredArgsConstructor
public class ClassificationApplier {

    private final TransactionRepository transactionRepository;
    private final CategoryRepository categoryRepository;
    private final ContextQuestionIssuer contextQuestionIssuer;
    private final BlockReflector blockReflector;

    // categoryIds: 카테고리 코드 → ID. blocksConfirmedAt이 null이면 블록 확정 전이라 블록 반영은 하지 않는다
    @Transactional
    public void apply(Long userId, ClassifyAiResponse.Result result, Map<String, Long> categoryIds,
                      LocalDateTime blocksConfirmedAt) {
        Transaction transaction = transactionRepository.findById(result.transactionId()).orElse(null);
        // 그 사이 사용자가 직접 분류했으면 덮어쓰지 않는다
        if (transaction == null || !transaction.isOwnedBy(userId) || transaction.getClassifiedBy() != null) {
            return;
        }
        Category before = transaction.getCategory();
        boolean excludedBefore = transaction.isExcluded();

        transaction.classifyAuto(category(result.categoryCode(), categoryIds), result.confidence(),
                "NEEDS_REVIEW".equals(result.status()) ? TransactionStatus.NEEDS_REVIEW : TransactionStatus.CONFIRMED,
                result.excluded());
        // 체크카드 중복은 목록에 안 보이므로 묻지 않는다 (같은 결제의 카드 쪽 거래로 묻는다)
        if (result.needsQuestion() && !result.excluded() && !transaction.isCheckCardDuplicate()) {
            contextQuestionIssuer.issue(transaction, result.questionType(), result.questionOptions());
        }

        // 카테고리나 소비 제외가 바뀌었을 때만 블록 반영을 다시 맞춘다 (답변으로 카테고리를 바꿀 때와 같다)
        boolean changed = !Objects.equals(before, transaction.getCategory())
                || excludedBefore != transaction.isExcluded();
        if (blocksConfirmedAt != null && changed) {
            blockReflector.reconcile(transaction, blocksConfirmedAt);
        }
    }

    private Category category(String code, Map<String, Long> categoryIds) {
        if (code == null) {
            return null;
        }
        Long id = categoryIds.get(code);
        if (id == null) {
            log.warn("모르는 카테고리 코드라 분류하지 않고 둡니다. code={}", code);
            return null;
        }
        return categoryRepository.getReferenceById(id);
    }
}

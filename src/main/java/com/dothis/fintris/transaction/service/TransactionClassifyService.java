package com.dothis.fintris.transaction.service;

import com.dothis.fintris.category.entity.Category;
import com.dothis.fintris.category.repository.CategoryRepository;
import com.dothis.fintris.transaction.client.ClassifyAiClient;
import com.dothis.fintris.transaction.client.ClassifyAiResponse;
import com.dothis.fintris.transaction.entity.Transaction;
import com.dothis.fintris.transaction.repository.TransactionRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

// 동기화 뒤 아직 분류 안 된 거래를 AI로 분류하고, 물어볼 거래에는 맥락 질문을 만든다 (F-20·F-15)
// AI 응답을 기다리는 동안 DB 트랜잭션을 잡지 않도록 이 클래스에는 @Transactional을 두지 않는다
@Slf4j
@Service
@RequiredArgsConstructor
public class TransactionClassifyService {

    private static final int MAX_APPLY_ATTEMPTS = 3;

    private final TransactionRepository transactionRepository;
    private final CategoryRepository categoryRepository;
    private final ClassifyAiClient classifyAiClient;
    private final ClassificationApplier classificationApplier;
    private final BlockReflector blockReflector;

    // AI가 실패하면 아무것도 바꾸지 않는다. 거래는 분류 전으로 남아 다음 동기화 때 다시 보낸다
    public void classifyNew(Long userId) {
        List<Transaction> targets = transactionRepository.findUnclassified(userId);
        if (targets.isEmpty()) {
            return;
        }
        Optional<List<ClassifyAiResponse.Result>> results = classifyAiClient.classify(userId, targets,
                ownTransfers(userId, targets));
        if (results.isEmpty()) {
            return;
        }
        Map<String, Long> categoryIds = categoryRepository.findAllByOrderByDisplayOrderAsc().stream()
                .collect(Collectors.toMap(Category::getCode, Category::getId));
        LocalDateTime blocksConfirmedAt = blockReflector.blocksConfirmedAt(userId).orElse(null);
        for (ClassifyAiResponse.Result result : results.get()) {
            applyWithRetry(userId, result, categoryIds, blocksConfirmedAt);
        }
    }

    // 분류할 거래의 앞뒤 10분까지 보고 내 계좌끼리 옮긴 짝을 찾는다
    private Set<Long> ownTransfers(Long userId, List<Transaction> targets) {
        LocalDateTime from = targets.getFirst().getOccurredAt().minus(OwnTransferMatcher.WINDOW);
        LocalDateTime to = targets.getLast().getOccurredAt().plus(OwnTransferMatcher.WINDOW);
        return OwnTransferMatcher.match(targets, transactionRepository.findAllForTransferMatch(userId, from, to));
    }

    // 한 거래가 실패해도 나머지는 계속한다. 실패한 거래는 분류 전으로 남아 다음 동기화 때 다시 보낸다
    private void applyWithRetry(Long userId, ClassifyAiResponse.Result result, Map<String, Long> categoryIds,
                                LocalDateTime blocksConfirmedAt) {
        for (int attempt = 1; ; attempt++) {
            try {
                classificationApplier.apply(userId, result, categoryIds, blocksConfirmedAt);
                return;
            } catch (OptimisticLockingFailureException e) {
                if (attempt >= MAX_APPLY_ATTEMPTS) {
                    log.warn("블록 충돌로 분류 저장을 건너뜀: transactionId={}", result.transactionId());
                    return;
                }
            } catch (RuntimeException e) {
                log.warn("분류 저장 실패: transactionId={}, cause={}", result.transactionId(), e.getClass().getSimpleName());
                return;
            }
        }
    }
}

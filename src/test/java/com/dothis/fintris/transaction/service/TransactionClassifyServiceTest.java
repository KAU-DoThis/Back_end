package com.dothis.fintris.transaction.service;

import com.dothis.fintris.category.repository.CategoryRepository;
import com.dothis.fintris.transaction.client.ClassifyAiClient;
import com.dothis.fintris.transaction.client.ClassifyAiResponse;
import com.dothis.fintris.transaction.entity.Transaction;
import com.dothis.fintris.transaction.repository.TransactionRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.OptimisticLockingFailureException;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class TransactionClassifyServiceTest {

    private static final Long USER_ID = 1L;

    @Mock TransactionRepository transactionRepository;
    @Mock CategoryRepository categoryRepository;
    @Mock ClassifyAiClient classifyAiClient;
    @Mock ClassificationApplier classificationApplier;
    @Mock BlockReflector blockReflector;
    @InjectMocks TransactionClassifyService service;

    private static ClassifyAiResponse.Result result(long transactionId) {
        return new ClassifyAiResponse.Result(transactionId, "FOOD", BigDecimal.ONE, "CONFIRMED", false, false, null, List.of());
    }

    @Test
    @DisplayName("AI가 실패하면 아무것도 저장하지 않는다")
    void nothingWhenAiFails() {
        List<Transaction> targets = List.of(Transaction.builder().occurredAt(LocalDateTime.of(2026, 12, 12, 9, 0)).build());
        when(transactionRepository.findUnclassified(USER_ID)).thenReturn(targets);
        when(classifyAiClient.classify(eq(USER_ID), eq(targets), any())).thenReturn(Optional.empty());

        service.classifyNew(USER_ID);

        verify(classificationApplier, never()).apply(any(), any(), any(), any());
    }

    @Test
    @DisplayName("블록 충돌이면 그 거래만 다시 시도하고, 나머지 거래도 저장한다")
    void retriesOnConflict() {
        List<Transaction> targets = List.of(Transaction.builder().occurredAt(LocalDateTime.of(2026, 12, 12, 9, 0)).build(),
                Transaction.builder().occurredAt(LocalDateTime.of(2026, 12, 12, 10, 0)).build());
        when(transactionRepository.findUnclassified(USER_ID)).thenReturn(targets);
        when(classifyAiClient.classify(eq(USER_ID), eq(targets), any())).thenReturn(Optional.of(List.of(result(1), result(2))));
        when(blockReflector.blocksConfirmedAt(USER_ID)).thenReturn(Optional.empty());
        doThrow(new OptimisticLockingFailureException("conflict")).doNothing()
                .when(classificationApplier).apply(eq(USER_ID), eq(result(1)), any(), any());

        service.classifyNew(USER_ID);

        verify(classificationApplier, times(2)).apply(eq(USER_ID), eq(result(1)), any(), any());
        verify(classificationApplier).apply(eq(USER_ID), eq(result(2)), any(), any());
    }

    @Test
    @DisplayName("분류할 거래가 없으면 AI를 부르지 않는다")
    void noTargets() {
        when(transactionRepository.findUnclassified(USER_ID)).thenReturn(List.of());

        service.classifyNew(USER_ID);

        verify(classifyAiClient, never()).classify(any(), any(), any());
    }
}

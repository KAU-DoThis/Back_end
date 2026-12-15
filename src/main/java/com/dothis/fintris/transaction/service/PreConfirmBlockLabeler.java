package com.dothis.fintris.transaction.service;

import com.dothis.fintris.block.entity.Block;
import com.dothis.fintris.block.entity.BlockCategory;
import com.dothis.fintris.block.repository.BlockCategoryRepository;
import com.dothis.fintris.block.repository.BlockRepository;
import com.dothis.fintris.transaction.entity.Transaction;
import com.dothis.fintris.transaction.repository.TransactionRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Collectors;

// 블록 확정 전 거래에 거래 목록에서만 보여 줄 블록을 고른다 (QA 22행, F-21 반영 우선순위와 같은 규칙)
// 확정 전 거래는 블록 잔액에서 빼지 않으므로 t.block에 저장하지 않는다. t.block은 "잔액에서 뺐음" 표시라서
// 저장하면 블록 상세·소진 속도·홈·리포트 숫자와 동기화 뒤 다시 맞추기가 바뀐다
@Component
@RequiredArgsConstructor
public class PreConfirmBlockLabeler {

    private final TransactionRepository transactionRepository;
    private final BlockRepository blockRepository;
    private final BlockCategoryRepository blockCategoryRepository;
    private final BlockReflector blockReflector;
    private final BlockTargetResolver blockTargetResolver;

    // 거래 id → 표시용 블록. 기간 안의 확정 전 출금(취소·소비 제외 아님) 중 블록이 비어 있는 것만 고른다
    public Map<Long, Block> labels(Long userId, LocalDateTime from, LocalDateTime to) {
        Optional<LocalDateTime> confirmedAt = blockReflector.blocksConfirmedAt(userId);
        if (confirmedAt.isEmpty()) {
            return Map.of();
        }
        LocalDateTime end = confirmedAt.get().isBefore(to) ? confirmedAt.get() : to;
        if (!from.isBefore(end)) {
            return Map.of();
        }
        List<Transaction> transactions = transactionRepository.findSpent(userId, from, end).stream()
                .filter(transaction -> transaction.getBlock() == null)
                .toList();
        if (transactions.isEmpty()) {
            return Map.of();
        }
        List<Block> blocks = blockRepository.findAllByUser_IdAndDeletedAtIsNullOrderByDisplayOrderAsc(userId);
        Map<Long, Block> blockByCategory = categoryBlocks(userId, transactions);
        Map<Long, Block> labels = new HashMap<>();
        for (Transaction transaction : transactions) {
            Block categoryBlock = transaction.getCategory() == null
                    ? null : blockByCategory.get(transaction.getCategory().getId());
            blockTargetResolver.resolve(transaction, blocks, categoryBlock)
                    .ifPresent(block -> labels.put(transaction.getId(), block));
        }
        return labels;
    }

    private Map<Long, Block> categoryBlocks(Long userId, List<Transaction> transactions) {
        List<Long> categoryIds = transactions.stream()
                .map(Transaction::getCategory).filter(Objects::nonNull)
                .map(category -> category.getId()).distinct().toList();
        if (categoryIds.isEmpty()) {
            return Map.of();
        }
        return blockCategoryRepository.findAllByUser_IdAndCategory_IdIn(userId, categoryIds).stream()
                .collect(Collectors.toMap(link -> link.getCategory().getId(), BlockCategory::getBlock,
                        (first, second) -> first));
    }
}

package com.dothis.fintris.waitingfund.service;

import com.dothis.fintris.waitingfund.client.AllocationAiClient;
import com.dothis.fintris.waitingfund.dto.AllocationProposalResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

// 나눌 돈 'AI 제안' (F-05 AI 제안). 금액은 AI가 정하되 서버가 다시 검증하고, 못 쓰면 배분 화면 추천값으로 대신한다
// AI를 기다리는 동안 DB 트랜잭션을 잡지 않도록 이 클래스에는 @Transactional을 두지 않는다 (자료는 AllocationDraftService가 읽는다)
@Slf4j
@Service
@RequiredArgsConstructor
public class AllocationProposalService {

    static final String FALLBACK_TEXT = "상태가 안 좋은 블록부터 모자란 만큼 채웠어요";
    static final String EMPTY_FALLBACK_TEXT = "지금은 먼저 채울 블록이 없어요. 넣을 블록을 직접 골라 주세요";
    private static final int MAX_TEXT_LENGTH = 160;

    private final AllocationDraftService allocationDraftService;
    private final AllocationAiClient allocationAiClient;

    public AllocationProposalResponse propose(Long userId, Long waitingFundId) {
        AllocationDraftService.ProposalInput input =
                allocationDraftService.proposalInput(userId, waitingFundId, UUID.randomUUID().toString());
        return allocationAiClient.propose(input.request())
                .flatMap(result -> validated(userId, waitingFundId, input, result))
                .orElseGet(() -> fallback(waitingFundId, input));
    }

    // 내 블록 중 넣을 수 있는 블록에, 양수 금액으로, 블록마다 한 번씩, 합계가 나눌 돈 이하일 때만 쓴다
    private Optional<AllocationProposalResponse> validated(Long userId, Long waitingFundId,
                                                           AllocationDraftService.ProposalInput input,
                                                           AllocationAiClient.Result result) {
        if (result.allocations() == null || result.allocations().isEmpty()
                || (result.waitingFundId() != null && !result.waitingFundId().equals(waitingFundId))) {
            return reject(userId, waitingFundId, "비었거나 다른 나눌 돈");
        }
        List<AllocationProposalResponse.Item> items = new ArrayList<>();
        Set<Long> seen = new HashSet<>();
        long total = 0;
        for (AllocationAiClient.Item item : result.allocations()) {
            if (item == null || item.blockId() == null || item.amount() == null || item.amount() <= 0
                    || !input.receivableBlockIds().contains(item.blockId()) || !seen.add(item.blockId())) {
                return reject(userId, waitingFundId, "넣을 수 없는 블록이나 금액");
            }
            // 남은 나눌 돈과 비교하므로 더해도 long이 넘치지 않는다
            if (item.amount() > input.fundAmount() - total) {
                return reject(userId, waitingFundId, "합계가 나눌 돈보다 큼");
            }
            total += item.amount();
            items.add(new AllocationProposalResponse.Item(item.blockId(), item.amount()));
        }
        String text = result.text() == null || result.text().isBlank() ? FALLBACK_TEXT : trim(result.text().strip());
        return Optional.of(new AllocationProposalResponse(waitingFundId, items, text, true));
    }

    private static Optional<AllocationProposalResponse> reject(Long userId, Long waitingFundId, String reason) {
        log.warn("나눌 돈 AI 제안을 쓰지 않습니다. userId={}, waitingFundId={}, reason={}", userId, waitingFundId, reason);
        return Optional.empty();
    }

    private static AllocationProposalResponse fallback(Long waitingFundId, AllocationDraftService.ProposalInput input) {
        List<AllocationProposalResponse.Item> items = input.fallback().entrySet().stream()
                .filter(entry -> entry.getValue() > 0)
                .map(entry -> new AllocationProposalResponse.Item(entry.getKey(), entry.getValue()))
                .toList();
        return new AllocationProposalResponse(waitingFundId, items,
                items.isEmpty() ? EMPTY_FALLBACK_TEXT : FALLBACK_TEXT, false);
    }

    private static String trim(String text) {
        return text.length() <= MAX_TEXT_LENGTH ? text : text.substring(0, MAX_TEXT_LENGTH);
    }
}

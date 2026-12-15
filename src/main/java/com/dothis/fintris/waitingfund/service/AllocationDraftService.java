package com.dothis.fintris.waitingfund.service;

import com.dothis.fintris.block.dto.BlockResponse;
import com.dothis.fintris.block.entity.Block;
import com.dothis.fintris.block.entity.BlockRule;
import com.dothis.fintris.block.entity.BlockStatus;
import com.dothis.fintris.block.entity.BlockType;
import com.dothis.fintris.block.repository.BlockRepository;
import com.dothis.fintris.block.service.BlockStatusJudge;
import com.dothis.fintris.block.service.BlockStatusService;
import com.dothis.fintris.block.simulation.BlockSimulationService;
import com.dothis.fintris.global.exception.GeneralException;
import com.dothis.fintris.saving.entity.SavingGoal;
import com.dothis.fintris.saving.repository.SavingGoalRepository;
import com.dothis.fintris.waitingfund.client.AllocationAiRequest;
import com.dothis.fintris.waitingfund.code.WaitingFundErrorCode;
import com.dothis.fintris.waitingfund.dto.AllocationDraftResponse;
import com.dothis.fintris.waitingfund.dto.WaitingFundResponse;
import com.dothis.fintris.waitingfund.entity.WaitingFund;
import com.dothis.fintris.waitingfund.entity.WaitingFundSource;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

// 배분하기 화면 초기값: 요약 카드 내역, 넣을 수 있는 블록과 처음 채워 둘 금액 (06 절약분 · 06-C 추가 입금)
// 금액 계산은 미리보기·확정과 같은 부족액(BlockSimulationService.shortfall)을 쓴다. 저장하는 것은 없다
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class AllocationDraftService {

    private static final ZoneId KST = ZoneId.of("Asia/Seoul");
    static final String SAVING_NOTE = "아낀 돈은 생활비에서 꺼내서 나눠요";
    static final String EXTRA_INCOME_NOTE = "매달 들어오는 입금이 아니라서 절약분·월급과 따로 모아뒀어요";

    private final BlockSimulationService blockSimulationService;
    private final BlockRepository blockRepository;
    private final BlockStatusService blockStatusService;
    private final SavingGoalRepository savingGoalRepository;

    private record Candidate(Block block, BlockResponse view, long shortfall, boolean canReceive) {
    }

    // AI 제안에 쓰는 자료: AI에 보낼 요청, 넣을 수 있는 블록, AI가 실패했을 때 대신 줄 추천값(배분 화면 suggestedAmount와 같음)
    public record ProposalInput(long fundAmount, AllocationAiRequest request, Set<Long> receivableBlockIds,
                                Map<Long, Long> fallback) {
    }

    public AllocationDraftResponse getDraft(Long userId, Long waitingFundId) {
        WaitingFund fund = findOpenFund(userId, waitingFundId);
        List<Candidate> candidates = candidates(userId);
        Map<Long, Long> suggested = suggest(candidates, fund.getAmount());
        List<AllocationDraftResponse.Target> targets = candidates.stream()
                .map(candidate -> toTarget(candidate, fund.getSource(),
                        suggested.getOrDefault(candidate.block().getId(), 0L)))
                .toList();

        return new AllocationDraftResponse(WaitingFundResponse.from(fund), breakdown(fund), note(fund.getSource()),
                targets);
    }

    public ProposalInput proposalInput(Long userId, Long waitingFundId, String requestId) {
        WaitingFund fund = findOpenFund(userId, waitingFundId);
        List<Candidate> candidates = candidates(userId);
        List<AllocationAiRequest.AiBlock> blocks = candidates.stream().map(AllocationDraftService::toAiBlock).toList();
        AllocationAiRequest request = new AllocationAiRequest(userId, requestId,
                new AllocationAiRequest.Fund(fund.getId(), fund.getAmount(), blankToNull(fund.getLabel())), blocks);
        Set<Long> receivable = candidates.stream().filter(Candidate::canReceive)
                .map(candidate -> candidate.block().getId())
                .collect(Collectors.toUnmodifiableSet());
        return new ProposalInput(fund.getAmount(), request, receivable, suggest(candidates, fund.getAmount()));
    }

    // 다 나눈 나눌 돈은 목록에서 빠지므로 배분 화면도 열지 않는다
    private WaitingFund findOpenFund(Long userId, Long waitingFundId) {
        WaitingFund fund = blockSimulationService.findOwnedFund(userId, waitingFundId);
        if (fund.getAmount() <= 0) {
            throw GeneralException.of(WaitingFundErrorCode.WAITING_FUND_NOT_FOUND);
        }
        return fund;
    }

    private List<Candidate> candidates(Long userId) {
        LocalDate today = LocalDate.now(KST);
        List<Block> blocks = blockRepository.findAllByUser_IdAndDeletedAtIsNullOrderByDisplayOrderAsc(userId);
        Map<Long, BlockStatusJudge.Judgement> statuses = blockStatusService.judgeAll(blocks);
        List<Candidate> candidates = new ArrayList<>();
        for (Block block : blocks) {
            BlockResponse view = BlockResponse.of(block, List.of(), statuses.get(block.getId()));
            long shortfall = blockSimulationService.shortfall(block, today);
            candidates.add(new Candidate(block, view, shortfall, canReceive(block, shortfall)));
        }
        candidates.sort(Comparator.comparingInt(AllocationDraftService::rank)
                .thenComparingInt(candidate -> candidate.block().getDisplayOrder()));
        return candidates;
    }

    private static AllocationAiRequest.AiBlock toAiBlock(Candidate candidate) {
        Block block = candidate.block();
        BlockResponse view = candidate.view();
        BlockRule rule = block.getRule();
        AllocationAiRequest.Rule aiRule = rule == null ? null : new AllocationAiRequest.Rule(
                rule.monthlyAmount(), rule.monthlyTarget(), rule.payAmount(), rule.payDay());
        return new AllocationAiRequest.AiBlock(
                block.getId(),
                block.getName(),
                block.getType().name(),
                Math.max(0, block.getBalance()),
                view.capacity(),
                block.getTargetAmount(),
                view.status() == null ? null : view.status().name(),
                block.isDefault(),
                block.getDueDate(),
                view.dDay(),
                aiRule,
                candidate.shortfall() > 0 ? candidate.shortfall() : null,
                candidate.canReceive());
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }

    // 목표형은 목표 금액을, 고정지출형은 이번 납부액을 다 채웠으면 더 넣을 필요가 없다
    static boolean canReceive(Block block, long shortfall) {
        return switch (block.getType()) {
            case GOAL -> block.getTargetAmount() == null || block.getBalance() < block.getTargetAmount();
            case FIXED -> shortfall > 0;
            case SPENDING -> true;
        };
    }

    // 넣을 수 있는 블록(상태가 나쁜 것 먼저) → 기본 블록 → 다 채운 블록
    private static int rank(Candidate candidate) {
        if (!candidate.canReceive()) {
            return 3;
        }
        if (candidate.block().isDefault()) {
            return 2;
        }
        return candidate.view().status() == BlockStatus.SAFE ? 1 : 0;
    }

    // 상태가 나쁜 블록에 모자란 만큼 먼저 넣고, 남는 돈은 첫 안전한 목표형 블록에 넣는다 (시안 06: 여행 먼저, 나머지는 저축)
    // 기본 블록에는 미리 넣지 않는다. 남은 돈은 사용자가 고르거나 leftoverTo로 처리한다
    private static Map<Long, Long> suggest(List<Candidate> candidates, long total) {
        Map<Long, Long> amounts = new LinkedHashMap<>();
        long left = total;
        for (Candidate candidate : candidates) {
            if (left <= 0 || candidate.block().isDefault() || !candidate.canReceive()
                    || candidate.view().status() == BlockStatus.SAFE) {
                continue;
            }
            long amount = Math.min(candidate.shortfall(), left);
            if (amount > 0) {
                amounts.put(candidate.block().getId(), amount);
                left -= amount;
            }
        }
        if (left > 0) {
            long rest = left;
            candidates.stream()
                    .filter(candidate -> !candidate.block().isDefault() && candidate.canReceive()
                            && candidate.block().getType() == BlockType.GOAL
                            && candidate.view().status() == BlockStatus.SAFE)
                    .findFirst()
                    .ifPresent(goal -> amounts.merge(goal.block().getId(), rest, Long::sum));
        }
        return amounts;
    }

    private static AllocationDraftResponse.Target toTarget(Candidate candidate, WaitingFundSource source,
                                                           long suggestedAmount) {
        Block block = candidate.block();
        BlockResponse view = candidate.view();
        return new AllocationDraftResponse.Target(
                block.getId(),
                title(block, source),
                caption(candidate, source),
                view.color(),
                view.status(),
                view.fillRate() == null ? 0 : view.fillRate(),
                block.isDefault(),
                candidate.canReceive(),
                suggestedAmount,
                block.getVersion());
    }

    // 절약분은 생활비에서 꺼낸 돈이라 '그냥 두기', 그 밖의 돈은 '넣기'
    static String title(Block block, WaitingFundSource source) {
        if (!block.isDefault()) {
            return block.getName();
        }
        return block.getName() + (source == WaitingFundSource.SAVING ? "에 그냥 두기" : "에 넣기");
    }

    private static String caption(Candidate candidate, WaitingFundSource source) {
        Block block = candidate.block();
        BlockResponse view = candidate.view();
        int fillRate = view.fillRate() == null ? 0 : view.fillRate();
        if (!candidate.canReceive()) {
            return block.getType() == BlockType.FIXED ? "이번 달 납부액을 채웠어요" : "목표를 다 채웠어요";
        }
        if (block.isDefault()) {
            return source == WaitingFundSource.SAVING ? "남는 만큼 생활비로" : "사용형 " + fillRate + "% 남음";
        }
        return switch (block.getType()) {
            case GOAL -> {
                if (view.status() != BlockStatus.SAFE && candidate.shortfall() > 0) {
                    yield "이번 달 " + won(candidate.shortfall()) + " 부족";
                }
                yield block.getTargetAmount() == null ? null
                        : "목표 " + won(block.getTargetAmount()) + " · " + fillRate + "%";
            }
            case FIXED -> "납부액 " + won(candidate.shortfall()) + " 부족";
            case SPENDING -> "사용형 " + fillRate + "% 남음";
        };
    }

    // 절약분이면 이 나눌 돈을 만든 확정 목표별 절약액(카테고리 이름). 그 밖의 돈은 내역이 없다
    private List<AllocationDraftResponse.BreakdownItem> breakdown(WaitingFund fund) {
        if (fund.getSource() != WaitingFundSource.SAVING) {
            return List.of();
        }
        List<AllocationDraftResponse.BreakdownItem> items = new ArrayList<>();
        for (SavingGoal goal : savingGoalRepository.findAllByWaitingFundIdOrderByIdAsc(fund.getId())) {
            Long saving = goal.getConfirmedSaving();
            if (saving != null && saving > 0) {
                items.add(new AllocationDraftResponse.BreakdownItem(goal.getCategory().getName(), saving));
            }
        }
        return items;
    }

    // TBD(기획): 안내 문구. FE 시안 문구를 그대로 쓴다
    static String note(WaitingFundSource source) {
        return switch (source) {
            case SAVING -> SAVING_NOTE;
            case EXTRA_INCOME -> EXTRA_INCOME_NOTE;
            default -> null;
        };
    }

    private static String won(long amount) {
        return String.format("%,d원", amount);
    }
}

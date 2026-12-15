package com.dothis.fintris.coach.service;

import com.dothis.fintris.block.dto.BlockResponse;
import com.dothis.fintris.block.service.BlockService;
import com.dothis.fintris.coach.client.CoachAiClient;
import com.dothis.fintris.coach.client.CoachAiJob;
import com.dothis.fintris.coach.client.CoachAiRequest;
import com.dothis.fintris.coach.client.CoachAiResponse;
import com.dothis.fintris.coach.client.CoachFinanceSnapshot;
import com.dothis.fintris.coach.dto.CoachJobResponse;
import com.dothis.fintris.coach.dto.CoachMessageRequest;
import com.dothis.fintris.coach.dto.CoachMessageResponse;
import com.dothis.fintris.coach.dto.CoachRoomResponse;
import com.dothis.fintris.coach.dto.ProposalActionResponse;
import com.dothis.fintris.coach.dto.ProposalCreateRequest;
import com.dothis.fintris.coach.dto.SavingGoalProposalCard;
import com.dothis.fintris.global.exception.GeneralException;
import com.dothis.fintris.home.service.HomeService;
import com.dothis.fintris.saving.service.SavingGoalProposalService;
import com.dothis.fintris.waitingfund.service.WaitingFundService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

// 초불이의 방 입장과 메시지 전달. 대화 기록은 AI 서버가 저장하고, 백엔드는 저장하지 않는다
// AI 응답 대기(최대 40초) 동안 DB 트랜잭션을 잡지 않도록 이 클래스에는 @Transactional을 두지 않는다
@Slf4j
@Service
@RequiredArgsConstructor
public class CoachChatService {

    // TBD(기획): 추천 질문. 입장이 느려지지 않도록 AI를 부르지 않고 고정 질문을 쓴다 (AI 담당과 협의)
    static final List<String> SUGGESTIONS = List.of(
            "이번 달 생활비 얼마 남았어?",
            "어디서 돈을 아낄 수 있을까?",
            "여행 블록에서 생활비로 5만원 옮겨줘");
    static final String AI_UNAVAILABLE_TEXT = "초불이가 잠깐 자리를 비웠어요. 블록 옮기기는 블록 화면에서 할 수 있어요.";
    private static final ZoneId KST = ZoneId.of("Asia/Seoul");
    static final Duration FINISHED_TTL = Duration.ofHours(1);
    static final String SAVING_GOAL_RETRY_TEXT = "어떤 지출을 줄여 볼지 다시 말해 주세요.";
    static final String TRANSFER_RETRY_TEXT = "어느 블록에서 어디로 얼마를 옮길지 다시 말해 주세요.";

    private final CoachAiClient coachAiClient;
    private final CoachProposalService coachProposalService;
    private final BlockService blockService;
    private final WaitingFundService waitingFundService;
    private final IgnoredWarningFinder ignoredWarningFinder;
    // 끝난 답. 서버 한 대 기준 메모리에 두고, AI가 Job을 지우는 시간(1시간)이 지나면 버린다
    private final Map<String, Finished> finished = new ConcurrentHashMap<>();
    private final SavingGoalProposalService savingGoalProposalService;
    private final CoachFinanceSnapshotBuilder financeSnapshotBuilder;
    private final HomeService homeService;

    private record Finished(CoachJobResponse response, Instant at) {
    }

    public CoachRoomResponse enter(Long userId) {
        List<BlockResponse> blocks = blockService.getBlocks(userId, null);
        Optional<Long> warnedBlockId = ignoredWarningFinder.findIgnored(userId, blockIds(blocks));
        MoodCalculator.Result mood = MoodCalculator.calculate(blocks, warnedBlockId.isPresent());
        return new CoachRoomResponse(UUID.randomUUID().toString(),
                CoachGreeting.of(mood.mood(), blocks, warnedBlockId.orElse(null)),
                SUGGESTIONS, mood.mood(), mood.score());
    }

    // 이동은 제안만 하고 아직 옮기지 않으므로, AI에 보낸 블록으로 정한 기분을 답에도 그대로 쓴다
    public CoachMessageResponse send(Long userId, CoachMessageRequest request) {
        List<BlockResponse> blocks = blockService.getBlocks(userId, null);
        MoodCalculator.Result mood = mood(userId, blocks);
        return toMessage(userId, coachAiClient.chat(aiRequest(userId, request, blocks, mood)))
                .withMood(mood.mood(), mood.score());
    }

    // 접수만 하고 바로 돌려준다. 앱은 check로 진행 상태(안내 문구·플랜 단계)와 답을 조회한다
    public CoachJobResponse submit(Long userId, CoachMessageRequest request) {
        List<BlockResponse> blocks = blockService.getBlocks(userId, null);
        MoodCalculator.Result mood = mood(userId, blocks);
        Optional<CoachAiJob.Accepted> accepted = coachAiClient.submit(aiRequest(userId, request, blocks, mood));
        if (accepted.isEmpty()) {
            return CoachJobResponse.done(null, null,
                    toMessage(userId, Optional.empty()).withMood(mood.mood(), mood.score()));
        }
        return CoachJobResponse.thinking(accepted.get().jobId(), accepted.get().messageSeq(), null, null);
    }

    public CoachJobResponse check(Long userId, String sessionId, String jobId, Long messageSeq) {
        String key = userId + ":" + sessionId + ":" + jobId + ":" + messageSeq;
        Finished cached = finished.get(key);
        if (cached != null) {
            return cached.response();
        }
        CoachAiClient.Progress progress = coachAiClient.check(userId, sessionId, jobId, messageSeq);
        if (progress.phase() == CoachAiClient.Phase.RUNNING) {
            return CoachJobResponse.thinking(jobId, messageSeq, progress.message(), progress.plan());
        }
        // 끝난 답은 키마다 한 번만 만든다. 앱이 여러 번 조회해도 이동 제안이 두 번 저장되지 않는다
        pruneFinished();
        return finished.computeIfAbsent(key, k -> new Finished(
                CoachJobResponse.done(jobId, messageSeq, finish(userId, progress)), Instant.now())).response();
    }

    // 답이 끝난 시점의 블록으로 기분을 다시 정한다
    private CoachMessageResponse finish(Long userId, CoachAiClient.Progress progress) {
        MoodCalculator.Result mood = mood(userId, blockService.getBlocks(userId, null));
        Optional<CoachAiResponse> reply = progress.phase() == CoachAiClient.Phase.DONE
                ? Optional.of(progress.reply()) : Optional.empty();
        return toMessage(userId, reply).withMood(mood.mood(), mood.score());
    }

    private MoodCalculator.Result mood(Long userId, List<BlockResponse> blocks) {
        return MoodCalculator.calculate(blocks, ignoredWarningFinder.findIgnored(userId, blockIds(blocks)).isPresent());
    }

    private static Set<Long> blockIds(List<BlockResponse> blocks) {
        return blocks.stream().map(BlockResponse::blockId).collect(Collectors.toSet());
    }

    private void pruneFinished() {
        Instant expired = Instant.now().minus(FINISHED_TTL);
        finished.values().removeIf(entry -> entry.at().isBefore(expired));
    }

    // 메시지마다 새 requestId를 쓴다. 같은 방에서 진행 중인 Job이 있으면 AI가 그 Job에 이어 받는다
    private CoachAiRequest aiRequest(Long userId, CoachMessageRequest request, List<BlockResponse> blocks,
                                     MoodCalculator.Result mood) {
        CoachFinanceSnapshot finance = financeSnapshotBuilder.build(userId, LocalDate.now(KST));
        return new CoachAiRequest(userId, request.sessionId(), UUID.randomUUID().toString(),
                request.text(), blocks, waitingFundService.getWaitingFunds(userId),
                new CoachAiRequest.AiMood(mood.mood().name().toLowerCase(Locale.ROOT)),
                finance.transactionCoverage(), finance.transactions(), finance.categories(), finance.savingGoals(),
                homeService.getDailyGuide(userId));
    }

    private CoachMessageResponse toMessage(Long userId, Optional<CoachAiResponse> reply) {
        if (reply.isEmpty()) {
            return new CoachMessageResponse(AI_UNAVAILABLE_TEXT, null, false);
        }
        CoachAiResponse.Question question = reply.get().question();
        if (question != null) {
            return new CoachMessageResponse(reply.get().text(), null, true, question.choices(), question.allowFreeText());
        }
        // AI는 한 번에 한 종류만 제안한다. 절약 목표 제안이 있으면 그걸 카드로 만든다
        if (reply.get().savingGoalProposal() != null) {
            return proposeSavingGoal(userId, reply.get().savingGoalProposal());
        }
        CoachAiResponse.Transfer transfer = reply.get().transfer();
        if (transfer == null) {
            return new CoachMessageResponse(reply.get().text(), null, true);
        }
        return propose(userId, transfer);
    }

    // 절약 목표 카드 문장도 숫자가 틀리지 않게 서버 문장을 쓴다. AI 문장은 다른 기준(직전 3개월 평균)일 수 있다
    private CoachMessageResponse proposeSavingGoal(Long userId, CoachAiResponse.SavingGoalProposal proposal) {
        SavingGoalProposalService.Result result = savingGoalProposalService.propose(userId,
                proposal.categoryId(), proposal.categoryCode(), proposal.targetAmount());
        if (result.card() == null) {
            return new CoachMessageResponse(savingGoalFailureText(result), null, true);
        }
        return new CoachMessageResponse(savingGoalText(result.card()), result.card(), true);
    }

    static String savingGoalText(SavingGoalProposalCard card) {
        String target = card.targetCount() != null
                ? card.targetCount() + "번으로"
                : won(card.targetAmount()) + "으로";
        return "지난달 %s에 %d번, %s 썼어요. %s 줄이면 %s 아낄 수 있어요. 목표로 정할까요?"
                .formatted(card.categoryName(), card.lastMonthCount(), won(card.lastMonthAmount()), target,
                        won(card.expectedSaving()));
    }

    static String savingGoalFailureText(SavingGoalProposalService.Result result) {
        return switch (result.failure()) {
            case ALREADY_ACTIVE -> "이미 진행 중인 " + result.categoryName() + " 절약 목표가 있어요. 절약 탭에서 확인해 보세요.";
            case NO_EXPECTED_SAVING -> "지난달 " + result.categoryName() + " 지출이 적어서 지금은 줄일 목표를 잡기 어려워요.";
            case CATEGORY_NOT_FOUND -> SAVING_GOAL_RETRY_TEXT;
        };
    }

    private static String won(long amount) {
        return String.format("%,d원", amount);
    }

    // 이동 카드 문장은 숫자가 틀리지 않게 서버 문장을 쓴다. AI가 준 블록·금액이 맞지 않으면 다시 묻는다
    private CoachMessageResponse propose(Long userId, CoachAiResponse.Transfer transfer) {
        if (transfer.fromBlockId() == null || transfer.toBlockId() == null
                || transfer.amount() == null || transfer.amount() <= 0) {
            return new CoachMessageResponse(TRANSFER_RETRY_TEXT, null, true);
        }
        try {
            ProposalActionResponse proposal = coachProposalService.propose(userId,
                    new ProposalCreateRequest(transfer.fromBlockId(), transfer.toBlockId(), transfer.amount()));
            return new CoachMessageResponse(proposal.text(), proposal.card(), true);
        } catch (GeneralException e) {
            log.warn("초불이 이동 제안 실패. userId={}, code={}", userId, e.getCode());
            return new CoachMessageResponse(TRANSFER_RETRY_TEXT, null, true);
        }
    }
}

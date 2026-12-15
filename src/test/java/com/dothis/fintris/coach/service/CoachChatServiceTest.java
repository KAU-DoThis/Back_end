package com.dothis.fintris.coach.service;

import com.dothis.fintris.block.code.BlockErrorCode;
import com.dothis.fintris.block.entity.BlockStatus;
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
import com.dothis.fintris.coach.entity.Mood;
import com.dothis.fintris.coach.entity.ProposalStatus;
import com.dothis.fintris.global.exception.GeneralException;
import com.dothis.fintris.home.dto.HomeResponse;
import com.dothis.fintris.home.service.HomeService;
import com.dothis.fintris.waitingfund.service.WaitingFundService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import com.dothis.fintris.coach.dto.SavingGoalProposalCard;
import com.dothis.fintris.saving.service.SavingGoalProposalService;
import java.time.LocalDate;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CoachChatServiceTest {

    private static final Long USER_ID = 1L;
    private static final CoachMessageRequest MESSAGE = new CoachMessageRequest("session-1", "여행에서 생활비로 5만원 옮겨줘");

    @Mock CoachAiClient coachAiClient;
    @Mock CoachProposalService coachProposalService;
    @Mock BlockService blockService;
    @Mock WaitingFundService waitingFundService;
    @Mock IgnoredWarningFinder ignoredWarningFinder;
    @Mock SavingGoalProposalService savingGoalProposalService;
    @Mock CoachFinanceSnapshotBuilder financeSnapshotBuilder;
    @Mock HomeService homeService;
    @InjectMocks CoachChatService service;

    @BeforeEach
    void emptyFinance() {
        lenient().when(financeSnapshotBuilder.build(any(), any())).thenReturn(new CoachFinanceSnapshot(
                new CoachFinanceSnapshot.Coverage(LocalDate.of(2026, 9, 1), LocalDate.of(2026, 12, 15), true),
                List.of(), List.of(), List.of()));
    }

    @Test
    void 입장하면_대화_id와_기분에_맞는_인사를_준다() {
        CoachRoomResponse first = service.enter(USER_ID);
        CoachRoomResponse second = service.enter(USER_ID);

        assertThat(first.greeting()).isEqualTo(CoachGreeting.NO_BLOCK);
        assertThat(first.sessionId()).isNotBlank().isNotEqualTo(second.sessionId());
        assertThat(first.suggestions()).hasSize(3).isEqualTo(CoachChatService.SUGGESTIONS);
    }

    @Test
    void 입장하면_블록_상태로_정한_기분을_준다() {
        when(blockService.getBlocks(USER_ID, null)).thenReturn(List.of(
                MoodCalculatorTest.block(BlockStatus.SAFE), MoodCalculatorTest.block(BlockStatus.DANGER)));

        CoachRoomResponse response = service.enter(USER_ID);

        assertThat(response.mood()).isEqualTo(Mood.NEUTRAL);
        assertThat(response.moodScore()).isEqualTo(70);
        assertThat(response.greeting()).isEqualTo("생활비 블록이 조금 빠듯해요. 같이 살펴볼까요?");
    }

    @Test
    void 경고를_무시했으면_그_블록_이름으로_인사한다() {
        when(blockService.getBlocks(USER_ID, null)).thenReturn(List.of(MoodCalculatorTest.block(BlockStatus.CAUTION)));
        when(ignoredWarningFinder.findIgnored(eq(USER_ID), any())).thenReturn(Optional.of(1L));

        CoachRoomResponse response = service.enter(USER_ID);

        assertThat(response.mood()).isEqualTo(Mood.ANGRY);
        assertThat(response.greeting()).isEqualTo("생활비 블록, 경고 받고 나서 쓰는 속도가 더 빨라졌어요! 이번 주는 같이 줄여 봐요.");
    }

    @Test
    void 절약_목표_제안이면_서버가_계산한_카드와_서버_문장으로_답한다() {
        when(blockService.getBlocks(USER_ID, null)).thenReturn(List.of());
        when(waitingFundService.getWaitingFunds(USER_ID)).thenReturn(List.of());
        when(coachAiClient.chat(any())).thenReturn(Optional.of(new CoachAiResponse("3개월 평균 대비 줄여볼까요?", null, null,
                new CoachAiResponse.SavingGoalProposal(4L, "TRANSPORT", 60_000L))));
        SavingGoalProposalCard card = new SavingGoalProposalCard(SavingGoalProposalCard.TYPE, 4L, "택시", 4, 56_000,
                LocalDate.of(2026, 12, 13), LocalDate.of(2027, 1, 12), 21L, 84_000, 6, 14_000L, 28_000);
        when(savingGoalProposalService.propose(USER_ID, 4L, "TRANSPORT", 60_000L))
                .thenReturn(new SavingGoalProposalService.Result(card, null, "택시"));

        CoachMessageResponse response = service.send(USER_ID, MESSAGE);

        assertThat(response.card()).isEqualTo(card);
        assertThat(response.text()).isEqualTo("지난달 택시에 6번, 84,000원 썼어요. 4번으로 줄이면 28,000원 아낄 수 있어요. 목표로 정할까요?");
        verify(coachProposalService, never()).propose(any(), any());
    }

    @Test
    void 절약_목표_카드를_못_만들면_이유를_문장으로_답한다() {
        when(blockService.getBlocks(USER_ID, null)).thenReturn(List.of());
        when(waitingFundService.getWaitingFunds(USER_ID)).thenReturn(List.of());
        when(coachAiClient.chat(any())).thenReturn(Optional.of(new CoachAiResponse("줄여볼까요?", null, null,
                new CoachAiResponse.SavingGoalProposal(4L, null, null))));
        when(savingGoalProposalService.propose(USER_ID, 4L, null, null)).thenReturn(
                new SavingGoalProposalService.Result(null, SavingGoalProposalService.Failure.ALREADY_ACTIVE, "택시"));

        CoachMessageResponse response = service.send(USER_ID, MESSAGE);

        assertThat(response.card()).isNull();
        assertThat(response.text()).isEqualTo("이미 진행 중인 택시 절약 목표가 있어요. 절약 탭에서 확인해 보세요.");
    }

    @Test
    void 금액_목표_카드_문장은_목표_금액으로_말한다() {
        SavingGoalProposalCard card = new SavingGoalProposalCard(SavingGoalProposalCard.TYPE, 4L, "택시", null, 30_000,
                LocalDate.of(2026, 12, 13), LocalDate.of(2027, 1, 12), null, 50_000, 1, 50_000L, 20_000);

        assertThat(CoachChatService.savingGoalText(card))
                .isEqualTo("지난달 택시에 1번, 50,000원 썼어요. 30,000원으로 줄이면 20,000원 아낄 수 있어요. 목표로 정할까요?");
    }

    @Test
    void 되묻는_질문이면_선택지와_직접_입력_여부를_같이_내린다() {
        when(blockService.getBlocks(USER_ID, null)).thenReturn(List.of());
        when(waitingFundService.getWaitingFunds(USER_ID)).thenReturn(List.of());
        when(coachAiClient.chat(any())).thenReturn(Optional.of(new CoachAiResponse("한 달 목표 지출액은 얼마야?", null,
                new CoachAiResponse.Question(List.of("5만원", "6만원"), false))));

        CoachMessageResponse response = service.send(USER_ID, MESSAGE);

        assertThat(response).isEqualTo(new CoachMessageResponse("한 달 목표 지출액은 얼마야?", null, true,
                List.of("5만원", "6만원"), false).withMood(Mood.NEUTRAL, 50));
        verify(coachProposalService, never()).propose(any(), any());
    }

    @Test
    void 유저_id와_대화_id와_블록_정보를_붙여_AI에_보낸다() {
        when(blockService.getBlocks(USER_ID, null)).thenReturn(List.of());
        when(waitingFundService.getWaitingFunds(USER_ID)).thenReturn(List.of());
        when(coachAiClient.chat(any())).thenReturn(Optional.of(new CoachAiResponse("좋은 하루예요", null)));

        CoachMessageResponse response = service.send(USER_ID, MESSAGE);

        ArgumentCaptor<CoachAiRequest> request = ArgumentCaptor.forClass(CoachAiRequest.class);
        verify(coachAiClient).chat(request.capture());
        assertThat(request.getValue().userId()).isEqualTo(USER_ID);
        assertThat(request.getValue().sessionId()).isEqualTo("session-1");
        assertThat(request.getValue().requestId()).isNotBlank();
        assertThat(request.getValue().text()).isEqualTo("여행에서 생활비로 5만원 옮겨줘");
        assertThat(response).isEqualTo(new CoachMessageResponse("좋은 하루예요", null, true).withMood(Mood.NEUTRAL, 50));
        verify(coachProposalService, never()).propose(any(), any());
    }

    @Test
    void 오늘_쓸_수_있는_돈은_홈과_같은_값을_AI에_보낸다() {
        HomeResponse.DailyGuide guide = new HomeResponse.DailyGuide(
                1L, "생활비", 800_000L, 50_000L, 12_000L, 38_000L, 16L, "BLOCK_PERIOD");
        when(homeService.getDailyGuide(USER_ID)).thenReturn(guide);
        when(coachAiClient.chat(any())).thenReturn(Optional.of(new CoachAiResponse("오늘은 5만원까지 괜찮아요", null)));

        service.send(USER_ID, MESSAGE);

        ArgumentCaptor<CoachAiRequest> request = ArgumentCaptor.forClass(CoachAiRequest.class);
        verify(coachAiClient).chat(request.capture());
        assertThat(request.getValue().dailyGuide()).isEqualTo(guide);
    }

    @Test
    void 이동을_시킨_말이면_제안_카드를_붙인다() {
        when(coachAiClient.chat(any())).thenReturn(Optional.of(
                new CoachAiResponse("옮겨 드릴게요", new CoachAiResponse.Transfer(3L, 1L, 50_000L))));
        Object card = new Object();
        when(coachProposalService.propose(eq(USER_ID), eq(new ProposalCreateRequest(3L, 1L, 50_000L))))
                .thenReturn(new ProposalActionResponse(31L, ProposalStatus.PENDING, "이렇게 옮길까요?", card));

        CoachMessageResponse response = service.send(USER_ID, MESSAGE);

        assertThat(response.text()).isEqualTo("이렇게 옮길까요?");
        assertThat(response.card()).isSameAs(card);
        assertThat(response.aiAvailable()).isTrue();
    }

    @Test
    void AI가_없는_블록을_주면_다시_묻는다() {
        when(coachAiClient.chat(any())).thenReturn(Optional.of(
                new CoachAiResponse("옮겨 드릴게요", new CoachAiResponse.Transfer(99L, 1L, 50_000L))));
        when(coachProposalService.propose(eq(USER_ID), any()))
                .thenThrow(GeneralException.of(BlockErrorCode.BLOCK_NOT_FOUND));

        CoachMessageResponse response = service.send(USER_ID, MESSAGE);

        assertThat(response).isEqualTo(new CoachMessageResponse(CoachChatService.TRANSFER_RETRY_TEXT, null, true)
                .withMood(Mood.NEUTRAL, 50));
    }

    @Test
    void 금액이_비었으면_제안하지_않고_다시_묻는다() {
        when(coachAiClient.chat(any())).thenReturn(Optional.of(
                new CoachAiResponse("옮겨 드릴게요", new CoachAiResponse.Transfer(3L, 1L, null))));

        CoachMessageResponse response = service.send(USER_ID, MESSAGE);

        assertThat(response.text()).isEqualTo(CoachChatService.TRANSFER_RETRY_TEXT);
        verify(coachProposalService, never()).propose(any(), any());
    }

    @Test
    void AI_서버가_답하지_못하면_고정_문장으로_답한다() {
        when(coachAiClient.chat(any())).thenReturn(Optional.empty());

        CoachMessageResponse response = service.send(USER_ID, MESSAGE);

        assertThat(response).isEqualTo(new CoachMessageResponse(CoachChatService.AI_UNAVAILABLE_TEXT, null, false)
                .withMood(Mood.NEUTRAL, 50));
    }

    @Test
    void 블록_상태로_정한_기분을_AI_요청과_답에_같이_싣는다() {
        when(blockService.getBlocks(USER_ID, null)).thenReturn(List.of(
                MoodCalculatorTest.block(BlockStatus.DANGER), MoodCalculatorTest.block(BlockStatus.DANGER)));
        when(coachAiClient.chat(any())).thenReturn(Optional.of(new CoachAiResponse("괜찮아요", null)));

        CoachMessageResponse response = service.send(USER_ID, MESSAGE);

        ArgumentCaptor<CoachAiRequest> request = ArgumentCaptor.forClass(CoachAiRequest.class);
        verify(coachAiClient).chat(request.capture());
        assertThat(request.getValue().mood()).isEqualTo(new CoachAiRequest.AiMood("worried"));
        assertThat(response.mood()).isEqualTo(Mood.WORRIED);
        assertThat(response.moodScore()).isEqualTo(40);
    }

    @Test
    void 접수하면_기다리지_않고_THINKING과_jobId를_준다() {
        when(coachAiClient.submit(any())).thenReturn(Optional.of(
                new CoachAiJob.Accepted("job-1", "queued", "/internal/ai/jobs/job-1", 1, 2L, true)));

        CoachJobResponse response = service.submit(USER_ID, MESSAGE);

        assertThat(response).isEqualTo(CoachJobResponse.thinking("job-1", 2L, null, null));
        verify(coachAiClient, never()).chat(any());
    }

    @Test
    void 접수하지_못하면_바로_DONE과_고정_문장() {
        when(coachAiClient.submit(any())).thenReturn(Optional.empty());

        CoachJobResponse response = service.submit(USER_ID, MESSAGE);

        assertThat(response.status()).isEqualTo(CoachJobResponse.Status.DONE);
        assertThat(response.reply()).isEqualTo(new CoachMessageResponse(CoachChatService.AI_UNAVAILABLE_TEXT, null, false)
                .withMood(Mood.NEUTRAL, 50));
    }

    @Test
    void 고민_중이면_안내_문구와_플랜_단계를_준다() {
        when(coachAiClient.check(USER_ID, "session-1", "job-1", 1L)).thenReturn(new CoachAiClient.Progress(
                CoachAiClient.Phase.RUNNING, "블록을 확인할게요.",
                new CoachAiJob.Plan("여행 자금 이동 준비", List.of(new CoachAiJob.Step("현재 블록 확인", "running"))), null));

        CoachJobResponse response = service.check(USER_ID, "session-1", "job-1", 1L);

        assertThat(response).isEqualTo(new CoachJobResponse("job-1", 1L, CoachJobResponse.Status.THINKING,
                "블록을 확인할게요.", new CoachJobResponse.Plan("여행 자금 이동 준비",
                List.of(new CoachJobResponse.Step("현재 블록 확인", "RUNNING"))), null));
    }

    @Test
    void 끝난_답을_여러_번_조회해도_이동_제안은_한_번만_만든다() {
        when(coachAiClient.check(USER_ID, "session-1", "job-1", 1L)).thenReturn(new CoachAiClient.Progress(
                CoachAiClient.Phase.DONE, null, null,
                new CoachAiResponse("옮겨 드릴게요", new CoachAiResponse.Transfer(3L, 1L, 50_000L))));
        Object card = new Object();
        when(coachProposalService.propose(eq(USER_ID), eq(new ProposalCreateRequest(3L, 1L, 50_000L))))
                .thenReturn(new ProposalActionResponse(31L, ProposalStatus.PENDING, "이렇게 옮길까요?", card));

        CoachJobResponse first = service.check(USER_ID, "session-1", "job-1", 1L);
        CoachJobResponse second = service.check(USER_ID, "session-1", "job-1", 1L);

        assertThat(first.status()).isEqualTo(CoachJobResponse.Status.DONE);
        assertThat(first.reply().card()).isSameAs(card);
        assertThat(second).isSameAs(first);
        verify(coachProposalService).propose(any(), any());
        verify(coachAiClient).check(any(), any(), any(), any());
    }

    @Test
    void AI가_실패하면_DONE과_고정_문장() {
        when(coachAiClient.check(USER_ID, "session-1", "job-1", 1L)).thenReturn(new CoachAiClient.Progress(
                CoachAiClient.Phase.FAILED, null, null, null));

        CoachJobResponse response = service.check(USER_ID, "session-1", "job-1", 1L);

        assertThat(response.reply()).isEqualTo(new CoachMessageResponse(CoachChatService.AI_UNAVAILABLE_TEXT, null, false)
                .withMood(Mood.NEUTRAL, 50));
    }

    @Test
    void 경고를_무시했으면_점수는_두고_기분만_분노로_싣는다() {
        when(blockService.getBlocks(USER_ID, null)).thenReturn(List.of(MoodCalculatorTest.block(BlockStatus.CAUTION)));
        when(ignoredWarningFinder.findIgnored(eq(USER_ID), any())).thenReturn(Optional.of(1L));
        when(coachAiClient.chat(any())).thenReturn(Optional.of(new CoachAiResponse("또 썼네요", null)));

        CoachMessageResponse response = service.send(USER_ID, MESSAGE);

        ArgumentCaptor<CoachAiRequest> request = ArgumentCaptor.forClass(CoachAiRequest.class);
        verify(coachAiClient).chat(request.capture());
        assertThat(request.getValue().mood()).isEqualTo(new CoachAiRequest.AiMood("angry"));
        assertThat(response.mood()).isEqualTo(Mood.ANGRY);
        assertThat(response.moodScore()).isEqualTo(85);
    }
}

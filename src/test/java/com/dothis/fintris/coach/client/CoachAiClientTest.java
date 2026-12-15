package com.dothis.fintris.coach.client;

import com.dothis.fintris.global.config.properties.AiProperties;
import com.dothis.fintris.home.dto.HomeResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.client.ExpectedCount.times;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class CoachAiClientTest {

    private static final String BASE = "http://ai.test";
    private static final String STATUS_PATH = "/internal/ai/jobs/job-1?userId=123&sessionId=room-1";
    private static final CoachAiRequest REQUEST =
            new CoachAiRequest(123L, "room-1", "req-1", "여행으로 5만원 옮겨줘", List.of(), List.of(),
                    new CoachAiRequest.AiMood("neutral"),
                    new CoachFinanceSnapshot.Coverage(LocalDate.of(2026, 9, 1), LocalDate.of(2026, 12, 15), true),
                    List.of(new CoachFinanceSnapshot.Transaction(201L, LocalDateTime.of(2026, 12, 3, 12, 0), 24_000L,
                            "OUT", "배민", "CARD", new CoachFinanceSnapshot.CategoryRef(12L, "DELIVERY_DINING", "배달/외식"),
                            "CONFIRMED", "AUTO", null, false, false, false, new CoachFinanceSnapshot.DutchPay(12_000L),
                            new CoachFinanceSnapshot.BlockRef(1L, "생활비"))),
                    List.of(new CoachFinanceSnapshot.Category(12L, "DELIVERY_DINING", "배달/외식", "EXPENSE")),
                    List.of(),
                    new HomeResponse.DailyGuide(1L, "생활비", 800_000L, 50_000L, 12_000L, 38_000L, 16L, "BLOCK_PERIOD"));

    private MockRestServiceServer server;
    private CoachAiClient client;
    private final List<Duration> sleeps = new ArrayList<>();
    private long now;
    private boolean interruptOnSleep;

    // 기다린 만큼 시간이 흐르는 가짜 시계. 요청이 오래 걸리는 경우는 now를 직접 늘린다
    private final CoachAiClient.Ticker ticker = new CoachAiClient.Ticker() {
        @Override
        public long nanoTime() {
            return now;
        }

        @Override
        public void sleep(Duration duration) throws InterruptedException {
            if (interruptOnSleep) {
                throw new InterruptedException();
            }
            sleeps.add(duration);
            now += duration.toNanos();
        }
    };

    @BeforeEach
    void setUp() {
        AiProperties properties = new AiProperties();
        properties.setBaseUrl(BASE + "/");
        properties.setInternalToken("token");
        RestClient.Builder builder = RestClient.builder();
        server = MockRestServiceServer.bindTo(builder).build();
        client = new CoachAiClient(properties, builder.build(), ticker, Runnable::run);
    }

    private void expectAccepted(String body) {
        server.expect(requestTo(BASE + CoachAiClient.CHAT_PATH))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header(CoachAiClient.INTERNAL_TOKEN_HEADER, "token"))
                .andExpect(jsonPath("$.requestId").value("req-1"))
                .andExpect(jsonPath("$.sessionId").value("room-1"))
                .andExpect(jsonPath("$.mood.type").value("neutral"))
                .andExpect(jsonPath("$.dailyGuide.todayAvailable").value(50000))
                .andExpect(jsonPath("$.dailyGuide.remainingDays").value(16))
                // AI(app/schemas/finance.py)가 읽는 키 이름·형식
                .andExpect(jsonPath("$.transactionCoverage.from").value("2026-09-01"))
                .andExpect(jsonPath("$.transactionCoverage.complete").value(true))
                .andExpect(jsonPath("$.transactions[0].transactionId").value(201))
                .andExpect(jsonPath("$.transactions[0].occurredAt").value("2026-12-03T12:00:00"))
                .andExpect(jsonPath("$.transactions[0].category.code").value("DELIVERY_DINING"))
                .andExpect(jsonPath("$.transactions[0].isCanceled").value(false))
                .andExpect(jsonPath("$.transactions[0].isOwnAccountTransfer").value(false))
                .andExpect(jsonPath("$.transactions[0].dutchPay.myShare").value(12000))
                .andExpect(jsonPath("$.categories[0].type").value("EXPENSE"))
                .andExpect(jsonPath("$.savingGoals").isArray())
                .andRespond(withStatus(HttpStatus.ACCEPTED).contentType(MediaType.APPLICATION_JSON).body(body));
    }

    private void expectAccepted() {
        expectAccepted("""
                {"jobId":"job-1","status":"queued","statusUrl":"%s","pollAfterSeconds":1,
                 "messageId":"m-1","messageSeq":1,"appended":false}""".formatted(STATUS_PATH));
    }

    private void expectStatus(String body) {
        server.expect(requestTo(BASE + STATUS_PATH))
                .andExpect(method(HttpMethod.GET))
                .andExpect(header(CoachAiClient.INTERNAL_TOKEN_HEADER, "token"))
                .andRespond(withSuccess(body, MediaType.APPLICATION_JSON));
    }

    @Test
    void 접수_후_완료될_때까지_폴링해_result를_돌려준다() {
        expectAccepted();
        expectStatus("""
                {"jobId":"job-1","status":"running","activity":{"code":"working"},"result":null}""");
        expectStatus("""
                {"jobId":"job-1","status":"completed","appliedInputSeq":1,
                 "result":{"text":"이동 제안이에요","transfer":{"fromBlockId":1,"toBlockId":8,"amount":50000}},
                 "error":null}""");

        Optional<CoachAiResponse> response = client.chat(REQUEST);

        assertThat(response).contains(new CoachAiResponse("이동 제안이에요",
                new CoachAiResponse.Transfer(1L, 8L, 50000L)));
        assertThat(sleeps).containsExactly(Duration.ofSeconds(1), Duration.ofSeconds(1));
        server.verify();
    }

    @Test
    void 접수만_하면_기다리지_않고_접수증을_돌려준다() {
        expectAccepted();

        Optional<CoachAiJob.Accepted> accepted = client.submit(REQUEST);

        assertThat(accepted).isPresent();
        assertThat(accepted.get().jobId()).isEqualTo("job-1");
        assertThat(accepted.get().messageSeq()).isEqualTo(1L);
        assertThat(sleeps).isEmpty();
        server.verify();
    }

    @Test
    void 진행_중이면_안내_문구와_플랜_단계를_돌려준다() {
        expectStatus("""
                {"jobId":"job-1","status":"running","message":"블록을 확인할게요.",
                 "plan":{"planId":"p1","title":"여행 자금 이동 준비","currentStepId":"s1",
                  "steps":[{"stepId":"s1","title":"현재 블록 확인","status":"running"},
                           {"stepId":"s2","title":"이동 제안 준비","status":"pending"}]},
                 "result":null}""");

        CoachAiClient.Progress progress = client.check(123L, "room-1", "job-1", 1L);

        assertThat(progress.phase()).isEqualTo(CoachAiClient.Phase.RUNNING);
        assertThat(progress.message()).isEqualTo("블록을 확인할게요.");
        assertThat(progress.plan()).isEqualTo(new CoachAiJob.Plan("여행 자금 이동 준비", List.of(
                new CoachAiJob.Step("현재 블록 확인", "running"), new CoachAiJob.Step("이동 제안 준비", "pending"))));
        server.verify();
    }

    @Test
    void 조회해서_끝났으면_답을_돌려준다() {
        expectStatus("""
                {"jobId":"job-1","status":"completed","appliedInputSeq":1,
                 "result":{"text":"좋은 하루예요","transfer":null}}""");

        CoachAiClient.Progress progress = client.check(123L, "room-1", "job-1", 1L);

        assertThat(progress.phase()).isEqualTo(CoachAiClient.Phase.DONE);
        assertThat(progress.reply()).isEqualTo(new CoachAiResponse("좋은 하루예요", null));
        server.verify();
    }

    @Test
    void 조회가_실패하면_FAILED() {
        server.expect(requestTo(BASE + STATUS_PATH))
                .andRespond(withStatus(HttpStatus.NOT_FOUND));

        assertThat(client.check(123L, "room-1", "job-1", 1L).phase()).isEqualTo(CoachAiClient.Phase.FAILED);
        server.verify();
    }

    @Test
    void Job이_실패하면_비워서_돌려준다() {
        expectAccepted();
        expectStatus("""
                {"jobId":"job-1","status":"failed","result":null,"error":{"code":"MODEL_TIMEOUT","retryable":true}}""");

        assertThat(client.chat(REQUEST)).isEmpty();
        server.verify();
    }

    @Test
    void 취소된_Job도_비워서_돌려준다() {
        expectAccepted();
        expectStatus("""
                {"jobId":"job-1","status":"cancelled","result":null,"error":null}""");

        assertThat(client.chat(REQUEST)).isEmpty();
        server.verify();
    }

    @Test
    void 기다리는_시간을_넘기면_Job을_취소하고_비워서_돌려준다() {
        expectAccepted();
        int polls = (int) CoachAiClient.MAX_WAIT.toSeconds();
        server.expect(times(polls), requestTo(BASE + STATUS_PATH))
                .andRespond(withSuccess("""
                        {"jobId":"job-1","status":"running"}""", MediaType.APPLICATION_JSON));
        server.expect(requestTo(BASE + "/internal/ai/jobs/job-1/cancel?userId=123&sessionId=room-1"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header(CoachAiClient.INTERNAL_TOKEN_HEADER, "token"))
                .andRespond(withSuccess("""
                        {"jobId":"job-1","status":"cancelled"}""", MediaType.APPLICATION_JSON));

        assertThat(client.chat(REQUEST)).isEmpty();
        assertThat(sleeps).hasSize(polls);
        server.verify();
    }

    private void expectCancel() {
        server.expect(requestTo(BASE + "/internal/ai/jobs/job-1/cancel?userId=123&sessionId=room-1"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header(CoachAiClient.INTERNAL_TOKEN_HEADER, "token"))
                .andRespond(withSuccess());
    }

    @Test
    void 상태_조회가_실패하면_Job을_취소하고_비워서_돌려준다() {
        expectAccepted();
        server.expect(requestTo(BASE + STATUS_PATH))
                .andRespond(withStatus(HttpStatus.INTERNAL_SERVER_ERROR));
        expectCancel();

        assertThat(client.chat(REQUEST)).isEmpty();
        server.verify();
    }

    @Test
    void 상태_조회가_리다이렉트되면_따라가지_않고_Job을_취소한다() {
        expectAccepted();
        server.expect(requestTo(BASE + STATUS_PATH))
                .andRespond(withStatus(HttpStatus.FOUND).location(java.net.URI.create("https://evil.test/jobs/job-1")));
        expectCancel();

        assertThat(client.chat(REQUEST)).isEmpty();
        server.verify();
    }

    @Test
    void 기다리다_인터럽트되면_Job을_취소하고_인터럽트_상태를_남긴다() {
        expectAccepted();
        expectCancel();
        interruptOnSleep = true;

        assertThat(client.chat(REQUEST)).isEmpty();
        assertThat(Thread.interrupted()).isTrue();
        server.verify();
    }

    @Test
    void 상태_응답이_비었으면_Job을_취소하고_비워서_돌려준다() {
        expectAccepted();
        expectStatus("""
                {"jobId":"job-1"}""");
        expectCancel();

        assertThat(client.chat(REQUEST)).isEmpty();
        server.verify();
    }

    @Test
    void 이어_붙인_입력을_반영하기_전에_완료됐으면_앞_메시지의_답을_쓰지_않는다() {
        expectAccepted("""
                {"jobId":"job-1","status":"running","statusUrl":"%s","pollAfterSeconds":1,
                 "messageId":"m-2","messageSeq":2,"appended":true}""".formatted(STATUS_PATH));
        expectStatus("""
                {"jobId":"job-1","status":"completed","appliedInputSeq":1,"result":{"text":"앞 메시지 답","transfer":null}}""");

        assertThat(client.chat(REQUEST)).isEmpty();
        server.verify();
    }

    @Test
    void 조회_요청에_걸린_시간도_기다린_시간에_넣는다() {
        expectAccepted();
        // 조회 한 번에 9초씩 걸리면 대기 1초와 합쳐 10초마다 한 번 → 40초 안에 4번만 조회한다
        server.expect(times(4), requestTo(BASE + STATUS_PATH))
                .andRespond(request -> {
                    now += Duration.ofSeconds(9).toNanos();
                    return withSuccess("""
                            {"jobId":"job-1","status":"running"}""", MediaType.APPLICATION_JSON).createResponse(request);
                });
        server.expect(requestTo(BASE + "/internal/ai/jobs/job-1/cancel?userId=123&sessionId=room-1"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withSuccess());

        assertThat(client.chat(REQUEST)).isEmpty();
        assertThat(sleeps).hasSize(4);
        server.verify();
    }

    @Test
    void 되묻는_질문은_text에_질문만_두고_선택지를_따로_돌려준다() {
        expectAccepted();
        expectStatus("""
                {"jobId":"job-1","status":"waiting_for_user","appliedInputSeq":1,
                 "interaction":{"type":"question","questionId":"q-7","question":"한 달 목표 지출액은 얼마야?",
                                "options":["5만원","6만원"],"allowFreeText":false}}""");

        assertThat(client.chat(REQUEST)).contains(new CoachAiResponse("한 달 목표 지출액은 얼마야?", null,
                new CoachAiResponse.Question(List.of("5만원", "6만원"), false)));
        server.verify();
    }

    @Test
    void 선택지가_없는_질문은_빈_선택지에_직접_입력을_허용한다() {
        expectAccepted();
        expectStatus("""
                {"jobId":"job-1","status":"waiting_for_user","appliedInputSeq":1,
                 "interaction":{"type":"question","questionId":"q-8","question":"어떤 카테고리를 줄일까?",
                                "options":null,"allowFreeText":false}}""");

        assertThat(client.chat(REQUEST)).contains(new CoachAiResponse("어떤 카테고리를 줄일까?", null,
                new CoachAiResponse.Question(List.of(), true)));
        server.verify();
    }

    @Test
    void 완료_결과의_절약_목표_제안은_카테고리와_금액만_읽는다() {
        expectAccepted();
        expectStatus("""
                {"jobId":"job-1","status":"completed","appliedInputSeq":1,
                 "result":{"text":"줄여볼까요?","transfer":null,
                   "savingGoalProposal":{"categoryId":92,"categoryCode":"TRANSPORT","categoryName":"교통",
                     "baseAmount":84000,"targetAmount":60000,"expectedSaving":24000,
                     "startDate":"2026-12-12","endDate":"2027-01-11","linkedBlockId":8,"suggestionId":null,
                     "requiresUserConfirmation":true}}}""");

        assertThat(client.chat(REQUEST)).contains(new CoachAiResponse("줄여볼까요?", null, null,
                new CoachAiResponse.SavingGoalProposal(92L, "TRANSPORT", 60_000L)));
        server.verify();
    }

    @Test
    void 완료_결과에_question이_와도_읽지_않는다() {
        expectAccepted();
        expectStatus("""
                {"jobId":"job-1","status":"completed","appliedInputSeq":1,
                 "result":{"text":"좋아요","transfer":null,"question":{"choices":["A"],"allowFreeText":false}}}""");

        assertThat(client.chat(REQUEST)).contains(new CoachAiResponse("좋아요", null));
        server.verify();
    }

    @Test
    void 이어_붙인_입력이_반영되기_전의_질문은_건너뛰고_계속_기다린다() {
        expectAccepted("""
                {"jobId":"job-1","status":"waiting_for_user","statusUrl":"%s","pollAfterSeconds":2,
                 "messageId":"m-2","messageSeq":2,"appended":true}""".formatted(STATUS_PATH));
        expectStatus("""
                {"jobId":"job-1","status":"waiting_for_user","appliedInputSeq":1,
                 "interaction":{"type":"question","questionId":"q-7","question":"이전 질문","options":[]}}""");
        expectStatus("""
                {"jobId":"job-1","status":"completed","appliedInputSeq":2,"result":{"text":"알겠어요","transfer":null}}""");

        assertThat(client.chat(REQUEST)).contains(new CoachAiResponse("알겠어요", null));
        assertThat(sleeps).containsExactly(Duration.ofSeconds(2), Duration.ofSeconds(2));
        server.verify();
    }

    @Test
    void 상태_주소가_다른_호스트면_따라가지_않는다() {
        expectAccepted("""
                {"jobId":"job-1","status":"queued","statusUrl":"https://evil.test/jobs/job-1","pollAfterSeconds":1}""");

        assertThat(client.chat(REQUEST)).isEmpty();
        assertThat(sleeps).isEmpty();
        server.verify();
    }

    @Test
    void 접수가_거절되면_비워서_돌려준다() {
        server.expect(requestTo(BASE + CoachAiClient.CHAT_PATH))
                .andRespond(withStatus(HttpStatus.UNPROCESSABLE_CONTENT));

        assertThat(client.chat(REQUEST)).isEmpty();
        server.verify();
    }

    @Test
    void 완료됐는데_문장이_비었으면_비워서_돌려준다() {
        expectAccepted();
        expectStatus("""
                {"jobId":"job-1","status":"completed","result":{"text":" ","transfer":null}}""");

        assertThat(client.chat(REQUEST)).isEmpty();
        server.verify();
    }
}

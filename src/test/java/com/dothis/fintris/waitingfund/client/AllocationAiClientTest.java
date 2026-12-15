package com.dothis.fintris.waitingfund.client;

import com.dothis.fintris.global.config.properties.AiProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.client.ExpectedCount.manyTimes;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class AllocationAiClientTest {

    private static final String BASE = "http://ai.test";
    private static final String STATUS_PATH = "/internal/ai/jobs/job-1?userId=1";
    private static final String ACCEPTED = """
            {"jobId":"job-1","status":"queued","statusUrl":"%s","pollAfterSeconds":1}""".formatted(STATUS_PATH);
    private static final AllocationAiRequest REQUEST = new AllocationAiRequest(1L, "req-1",
            new AllocationAiRequest.Fund(12L, 120_000, "추가 입금"),
            List.of(new AllocationAiRequest.AiBlock(4L, "관리비", "FIXED", 20_000, 100_000L, null, "CAUTION", false,
                    LocalDate.of(2026, 12, 25), 2L, new AllocationAiRequest.Rule(null, null, 100_000L, 25),
                    80_000L, true)));

    private MockRestServiceServer server;
    private AllocationAiClient client;
    private long now;

    private final AllocationAiClient.Ticker ticker = new AllocationAiClient.Ticker() {
        @Override
        public long nanoTime() {
            return now;
        }

        @Override
        public void sleep(Duration duration) {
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
        client = new AllocationAiClient(properties, builder.build(), ticker);
    }

    @Test
    void 접수한_뒤_완료될_때까지_조회해서_제안을_돌려준다() {
        server.expect(requestTo(BASE + AllocationAiClient.PROPOSE_PATH))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header(AllocationAiClient.INTERNAL_TOKEN_HEADER, "token"))
                // AI(app/schemas/allocation.py)가 읽는 키 이름·형식
                .andExpect(jsonPath("$.userId").value(1))
                .andExpect(jsonPath("$.requestId").value("req-1"))
                .andExpect(jsonPath("$.waitingFund.waitingFundId").value(12))
                .andExpect(jsonPath("$.waitingFund.amount").value(120000))
                .andExpect(jsonPath("$.blocks[0].blockId").value(4))
                .andExpect(jsonPath("$.blocks[0].isDefault").value(false))
                .andExpect(jsonPath("$.blocks[0].dDay").value(2))
                .andExpect(jsonPath("$.blocks[0].dueDate").value("2026-12-25"))
                .andExpect(jsonPath("$.blocks[0].rule.payAmount").value(100000))
                .andExpect(jsonPath("$.blocks[0].shortfallAmount").value(80000))
                .andExpect(jsonPath("$.blocks[0].allocationAllowed").value(true))
                .andExpect(jsonPath("$.blocks[0].targetAmount").doesNotExist())
                .andRespond(withStatus(HttpStatus.ACCEPTED).contentType(MediaType.APPLICATION_JSON).body(ACCEPTED));
        server.expect(requestTo(BASE + STATUS_PATH))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("""
                        {"jobId":"job-1","status":"running"}""", MediaType.APPLICATION_JSON));
        server.expect(requestTo(BASE + STATUS_PATH))
                .andRespond(withSuccess("""
                        {"jobId":"job-1","status":"completed","type":"waiting_fund.allocation","result":{
                          "waitingFundId":12,"allocations":[{"blockId":4,"amount":80000}],
                          "allocatedAmount":80000,"remainingAmount":40000,
                          "text":"고정지출 납부에 부족한 금액을 먼저 보충하는 걸 추천해요."}}""",
                        MediaType.APPLICATION_JSON));

        Optional<AllocationAiClient.Result> result = client.propose(REQUEST);

        assertThat(result).contains(new AllocationAiClient.Result(12L,
                List.of(new AllocationAiClient.Item(4L, 80_000L)), "고정지출 납부에 부족한 금액을 먼저 보충하는 걸 추천해요."));
        server.verify();
    }

    @Test
    void 접수가_실패하면_비운다() {
        server.expect(requestTo(BASE + AllocationAiClient.PROPOSE_PATH))
                .andRespond(withStatus(HttpStatus.UNPROCESSABLE_ENTITY));

        assertThat(client.propose(REQUEST)).isEmpty();
    }

    @Test
    void Job이_실패하면_비운다() {
        server.expect(requestTo(BASE + AllocationAiClient.PROPOSE_PATH))
                .andRespond(withStatus(HttpStatus.ACCEPTED).contentType(MediaType.APPLICATION_JSON).body(ACCEPTED));
        server.expect(requestTo(BASE + STATUS_PATH))
                .andRespond(withSuccess("""
                        {"jobId":"job-1","status":"failed","error":{"code":"MODEL_ERROR"}}""",
                        MediaType.APPLICATION_JSON));

        assertThat(client.propose(REQUEST)).isEmpty();
    }

    @Test
    void 정해진_시간이_지나도_끝나지_않으면_비운다() {
        server.expect(requestTo(BASE + AllocationAiClient.PROPOSE_PATH))
                .andRespond(withStatus(HttpStatus.ACCEPTED).contentType(MediaType.APPLICATION_JSON).body(ACCEPTED));
        server.expect(manyTimes(), requestTo(BASE + STATUS_PATH))
                .andRespond(withSuccess("""
                        {"jobId":"job-1","status":"running"}""", MediaType.APPLICATION_JSON));

        assertThat(client.propose(REQUEST)).isEmpty();
        assertThat(now).isLessThanOrEqualTo(AllocationAiClient.MAX_WAIT.toNanos());
    }

    @Test
    void 상태_URL이_다른_호스트면_따라가지_않는다() {
        server.expect(requestTo(BASE + AllocationAiClient.PROPOSE_PATH))
                .andRespond(withStatus(HttpStatus.ACCEPTED).contentType(MediaType.APPLICATION_JSON).body("""
                        {"jobId":"job-1","status":"queued","statusUrl":"//evil.test/x"}"""));

        assertThat(client.propose(REQUEST)).isEmpty();
        server.verify();
    }
}

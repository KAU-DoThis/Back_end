package com.dothis.fintris.transaction.client;

import com.dothis.fintris.global.config.properties.AiProperties;
import com.dothis.fintris.transaction.entity.Transaction;
import com.dothis.fintris.transaction.entity.TransactionDirection;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class ClassifyAiClientTest {

    private static final String BASE = "http://ai.test";
    private static final String STATUS_PATH = "/internal/ai/jobs/job-1?userId=1";
    private static final String RESULT = """
            {"transactionId":120,"categoryCode":"FOOD","confidence":0.92,"status":"CONFIRMED","excluded":false,
             "needsQuestion":false,"questionType":null,"questionOptions":[]}""";

    private MockRestServiceServer server;
    private ClassifyAiClient client;
    private final List<Duration> sleeps = new ArrayList<>();

    @BeforeEach
    void setUp() {
        AiProperties properties = new AiProperties();
        properties.setBaseUrl(BASE + "/");
        properties.setInternalToken("token");
        RestClient.Builder builder = RestClient.builder();
        server = MockRestServiceServer.bindTo(builder).build();
        client = new ClassifyAiClient(properties, builder.build(), sleeps::add);
    }

    private Transaction transaction() {
        Transaction transaction = Transaction.builder().occurredAt(LocalDateTime.of(2026, 12, 12, 12, 30))
                .amount(9_000L).direction(TransactionDirection.OUT).merchantOrPayee("김밥천국").build();
        ReflectionTestUtils.setField(transaction, "id", 120L);
        return transaction;
    }

    private void expectAccepted() {
        server.expect(requestTo(BASE + ClassifyAiClient.CLASSIFY_PATH))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header(ClassifyAiClient.INTERNAL_TOKEN_HEADER, "token"))
                .andExpect(jsonPath("$.userId").value(1))
                .andExpect(jsonPath("$.transactions[0].transactionId").value(120))
                .andRespond(withStatus(HttpStatus.ACCEPTED).contentType(MediaType.APPLICATION_JSON).body("""
                        {"jobId":"job-1","status":"queued","statusUrl":"%s","pollAfterSeconds":1}""".formatted(STATUS_PATH)));
    }

    private void expectStatus(String body) {
        server.expect(requestTo(BASE + STATUS_PATH))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess(body, MediaType.APPLICATION_JSON));
    }

    @Test
    void 접수_후_완료될_때까지_조회해_결과를_돌려준다() {
        expectAccepted();
        expectStatus("""
                {"jobId":"job-1","status":"running","result":null}""");
        expectStatus("""
                {"jobId":"job-1","status":"completed","result":{"results":[%s]}}""".formatted(RESULT));

        Optional<List<ClassifyAiResponse.Result>> results = client.classify(1L, List.of(transaction()));

        assertThat(results).isPresent();
        assertThat(results.get().getFirst().categoryCode()).isEqualTo("FOOD");
        assertThat(sleeps).containsExactly(Duration.ofSeconds(1), Duration.ofSeconds(1));
        server.verify();
    }

    @Test
    void Job이_실패하면_비워서_돌려준다() {
        expectAccepted();
        expectStatus("""
                {"jobId":"job-1","status":"failed","result":null,"error":{"code":"MODEL_TIMEOUT"}}""");

        assertThat(client.classify(1L, List.of(transaction()))).isEmpty();
        server.verify();
    }

    @Test
    void 결과_건수가_요청과_다르면_비워서_돌려준다() {
        expectAccepted();
        expectStatus("""
                {"jobId":"job-1","status":"completed","result":{"results":[]}}""");

        assertThat(client.classify(1L, List.of(transaction()))).isEmpty();
        server.verify();
    }

    @Test
    void 상태_URL이_다른_호스트면_따라가지_않는다() {
        server.expect(requestTo(BASE + ClassifyAiClient.CLASSIFY_PATH))
                .andRespond(withStatus(HttpStatus.ACCEPTED).contentType(MediaType.APPLICATION_JSON).body("""
                        {"jobId":"job-1","status":"queued","statusUrl":"//evil.test/jobs/1","pollAfterSeconds":1}"""));

        assertThat(client.classify(1L, List.of(transaction()))).isEmpty();
        server.verify();
    }
}

package com.dothis.fintris.waitingfund.client;

import com.dothis.fintris.global.config.properties.AiProperties;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.http.client.ClientHttpRequestFactoryBuilder;
import org.springframework.boot.http.client.HttpClientSettings;
import org.springframework.boot.http.client.HttpRedirects;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Optional;

// 나눌 돈 'AI 제안' (AI 서버 내부 API). AI 레포 docs/integration/WAITING_FUND_ALLOCATION.ko.md 기준
// POST → 202 접수증 → statusUrl 폴링 → completed면 result에 allocations·text. 실패·시간 초과면 비워서 돌려주고
// 호출한 쪽이 규칙 계산 추천값으로 대신한다. 제안만 받을 뿐 잔액은 바꾸지 않는다
@Slf4j
@Component
public class AllocationAiClient {

    static final String PROPOSE_PATH = "/internal/ai/waiting-funds/allocation/propose";
    static final String INTERNAL_TOKEN_HEADER = "X-Internal-Token";
    static final String COMPLETED = "completed";
    static final String FAILED = "failed";
    static final String CANCELLED = "cancelled";
    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(3);
    private static final Duration READ_TIMEOUT = Duration.ofSeconds(10);
    // 버튼을 누르고 기다리는 화면이라 초불이 대화(40초)보다 짧게 끊고 추천값으로 대신한다
    static final Duration MAX_WAIT = Duration.ofSeconds(20);
    private static final int MIN_POLL_SECONDS = 1;
    private static final int MAX_POLL_SECONDS = 3;

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Accepted(String jobId, String status, String statusUrl, Integer pollAfterSeconds) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Snapshot(String jobId, String status, Result result) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Result(Long waitingFundId, List<Item> allocations, String text) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Item(Long blockId, Long amount) {
    }

    // 테스트에서 실제로 기다리지 않도록 뺀다
    interface Ticker {
        long nanoTime();

        void sleep(Duration duration) throws InterruptedException;
    }

    private static final Ticker SYSTEM_TICKER = new Ticker() {
        @Override
        public long nanoTime() {
            return System.nanoTime();
        }

        @Override
        public void sleep(Duration duration) throws InterruptedException {
            Thread.sleep(duration);
        }
    };

    private final AiProperties aiProperties;
    private final RestClient restClient;
    private final Ticker ticker;

    @Autowired
    public AllocationAiClient(AiProperties aiProperties, RestClient.Builder restClientBuilder) {
        this(aiProperties, restClientBuilder.clone()
                .requestFactory(ClientHttpRequestFactoryBuilder.detect()
                        // 리다이렉트로 내부 토큰이 다른 호스트에 가지 않도록 따라가지 않는다
                        .build(HttpClientSettings.defaults()
                                .withTimeouts(CONNECT_TIMEOUT, READ_TIMEOUT)
                                .withRedirects(HttpRedirects.DONT_FOLLOW)))
                .build(), SYSTEM_TICKER);
    }

    AllocationAiClient(AiProperties aiProperties, RestClient restClient, Ticker ticker) {
        this.aiProperties = aiProperties;
        this.restClient = restClient;
        this.ticker = ticker;
    }

    public Optional<Result> propose(AllocationAiRequest request) {
        long deadline = ticker.nanoTime() + MAX_WAIT.toNanos();
        Optional<Accepted> accepted = submit(request);
        if (accepted.isEmpty()) {
            return Optional.empty();
        }
        try {
            return poll(request.userId(), accepted.get(), deadline);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Optional.empty();
        }
    }

    private Optional<Accepted> submit(AllocationAiRequest request) {
        try {
            Accepted accepted = restClient.post()
                    .uri(URI.create(baseUrl() + PROPOSE_PATH))
                    .contentType(MediaType.APPLICATION_JSON)
                    .headers(this::setToken)
                    .body(request)
                    .retrieve()
                    .body(Accepted.class);
            if (accepted == null || accepted.jobId() == null || !isRelativePath(accepted.statusUrl())) {
                log.warn("나눌 돈 AI 제안 접수 응답이 올바르지 않습니다. userId={}", request.userId());
                return Optional.empty();
            }
            return Optional.of(accepted);
        } catch (RestClientException e) {
            log.warn("나눌 돈 AI 제안 호출 실패. userId={}, cause={}", request.userId(), cause(e));
            return Optional.empty();
        }
    }

    // 접수·조회에 걸린 시간도 세도록 실제로 흐른 시간으로 끊는다
    private Optional<Result> poll(Long userId, Accepted accepted, long deadline) throws InterruptedException {
        Duration interval = pollInterval(accepted.pollAfterSeconds());
        while (deadline - ticker.nanoTime() >= interval.toNanos()) {
            ticker.sleep(interval);
            Snapshot snapshot;
            try {
                snapshot = restClient.get()
                        .uri(URI.create(baseUrl() + accepted.statusUrl()))
                        .headers(this::setToken)
                        .retrieve()
                        .body(Snapshot.class);
            } catch (RestClientException e) {
                log.warn("나눌 돈 AI 제안 상태 조회 실패. userId={}, jobId={}, cause={}",
                        userId, accepted.jobId(), cause(e));
                return Optional.empty();
            }
            if (snapshot == null || snapshot.status() == null) {
                log.warn("나눌 돈 AI 제안 상태 응답이 비었습니다. userId={}, jobId={}", userId, accepted.jobId());
                return Optional.empty();
            }
            switch (snapshot.status()) {
                case COMPLETED -> {
                    return Optional.ofNullable(snapshot.result());
                }
                case FAILED, CANCELLED -> {
                    log.warn("나눌 돈 AI 제안 Job 종료. userId={}, jobId={}, status={}",
                            userId, accepted.jobId(), snapshot.status());
                    return Optional.empty();
                }
                default -> {
                    // queued·running: 계속 조회
                }
            }
        }
        log.warn("나눌 돈 AI 제안 응답 시간 초과. userId={}, jobId={}", userId, accepted.jobId());
        return Optional.empty();
    }

    // 토큰을 다른 호스트로 보내지 않도록 AI 서버 안의 상대 경로만 따라간다
    private static boolean isRelativePath(String url) {
        return url != null && url.startsWith("/") && !url.startsWith("//");
    }

    private static Duration pollInterval(Integer seconds) {
        int value = seconds == null ? MIN_POLL_SECONDS : seconds;
        return Duration.ofSeconds(Math.clamp(value, MIN_POLL_SECONDS, MAX_POLL_SECONDS));
    }

    private String baseUrl() {
        String base = aiProperties.getBaseUrl();
        return base.endsWith("/") ? base.substring(0, base.length() - 1) : base;
    }

    private void setToken(HttpHeaders headers) {
        String token = aiProperties.getInternalToken();
        if (token != null && !token.isBlank()) {
            headers.set(INTERNAL_TOKEN_HEADER, token);
        }
    }

    // 응답 본문이 로그에 섞이지 않도록 상태 코드나 예외 종류만 남긴다
    private static String cause(RestClientException e) {
        return e instanceof RestClientResponseException responseError
                ? "HTTP " + responseError.getStatusCode().value() : e.getClass().getSimpleName();
    }
}

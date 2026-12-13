package com.dothis.fintris.transaction.client;

import com.dothis.fintris.global.config.properties.AiProperties;
import com.dothis.fintris.transaction.entity.Transaction;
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
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;

// 거래 분류 (AI 서버 내부 API). AI는 Job으로 받는다: POST → 202 접수증 → statusUrl 조회 → completed면 result.results
// 동기화 백그라운드 스레드에서 부르므로 끝날 때까지 기다린다. 실패하면 비워서 돌려주고 거래는 다음 동기화 때 다시 보낸다
@Slf4j
@Component
public class ClassifyAiClient {

    static final String CLASSIFY_PATH = "/internal/v1/classify";
    static final String INTERNAL_TOKEN_HEADER = "X-Internal-Token";
    static final int MAX_BATCH = 100; // 연동명세 8절 권장
    // AI Job 제한 시간(120초)보다 조금 길게 기다린다
    static final Duration MAX_WAIT = Duration.ofSeconds(130);
    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(3);
    private static final Duration READ_TIMEOUT = Duration.ofSeconds(10);
    private static final int MIN_POLL_SECONDS = 1;
    private static final int MAX_POLL_SECONDS = 5;

    // 테스트에서 실제로 기다리지 않도록 뺀다
    interface Sleeper {
        void sleep(Duration duration) throws InterruptedException;
    }

    private final AiProperties aiProperties;
    private final RestClient restClient;
    private final Sleeper sleeper;

    @Autowired
    public ClassifyAiClient(AiProperties aiProperties, RestClient.Builder restClientBuilder) {
        this(aiProperties, restClientBuilder.clone()
                .requestFactory(ClientHttpRequestFactoryBuilder.detect()
                        // 리다이렉트로 내부 토큰이 다른 호스트에 가지 않도록 따라가지 않는다
                        .build(HttpClientSettings.defaults()
                                .withTimeouts(CONNECT_TIMEOUT, READ_TIMEOUT)
                                .withRedirects(HttpRedirects.DONT_FOLLOW)))
                .build(), Thread::sleep);
    }

    ClassifyAiClient(AiProperties aiProperties, RestClient restClient, Sleeper sleeper) {
        this.aiProperties = aiProperties;
        this.restClient = restClient;
        this.sleeper = sleeper;
    }

    // 묶음 하나라도 실패하면 전체를 비운다. 일부만 저장하면 다음 동기화 때 어느 거래를 다시 보낼지 헷갈린다
    public Optional<List<ClassifyAiResponse.Result>> classify(Long userId, List<Transaction> transactions) {
        return classify(userId, transactions, Set.of());
    }

    // ownTransferIds: 내 계좌끼리 옮긴 거래 ID (isOwnAccountTransfer로 보낸다)
    public Optional<List<ClassifyAiResponse.Result>> classify(Long userId, List<Transaction> transactions,
                                                              Set<Long> ownTransferIds) {
        List<ClassifyAiResponse.Result> results = new ArrayList<>(transactions.size());
        for (int from = 0; from < transactions.size(); from += MAX_BATCH) {
            List<Transaction> batch = transactions.subList(from, Math.min(from + MAX_BATCH, transactions.size()));
            Optional<List<ClassifyAiResponse.Result>> batchResults = classifyBatch(userId, batch, ownTransferIds);
            if (batchResults.isEmpty()) {
                return Optional.empty();
            }
            results.addAll(batchResults.get());
        }
        return Optional.of(results);
    }

    private Optional<List<ClassifyAiResponse.Result>> classifyBatch(Long userId, List<Transaction> batch,
                                                                    Set<Long> ownTransferIds) {
        try {
            Accepted accepted = restClient.post()
                    .uri(URI.create(baseUrl() + CLASSIFY_PATH))
                    .contentType(MediaType.APPLICATION_JSON)
                    .headers(this::setToken)
                    .body(ClassifyAiRequest.of(userId, batch, ownTransferIds))
                    .retrieve()
                    .body(Accepted.class);
            if (accepted == null || accepted.jobId() == null || !isRelativePath(accepted.statusUrl())) {
                log.warn("거래 분류 접수 응답이 올바르지 않습니다. userId={}", userId);
                return Optional.empty();
            }
            ClassifyAiResponse response = poll(userId, accepted);
            if (response == null || response.results() == null || response.results().size() != batch.size()) {
                log.warn("거래 분류 응답 건수가 요청과 다릅니다. userId={}, 요청={}", userId, batch.size());
                return Optional.empty();
            }
            return Optional.of(response.results());
        } catch (RestClientException e) {
            // 응답 본문에 가맹점명이 섞일 수 있어 상태 코드나 예외 종류만 남긴다
            log.warn("거래 분류 AI 호출 실패. userId={}, 건수={}, cause={}", userId, batch.size(), cause(e));
            return Optional.empty();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Optional.empty();
        }
    }

    // 끝나지 않으면 null. 기다린 시간은 조회 간격의 합으로 센다
    private ClassifyAiResponse poll(Long userId, Accepted accepted) throws InterruptedException {
        Duration interval = Duration.ofSeconds(Math.clamp(
                accepted.pollAfterSeconds() == null ? MIN_POLL_SECONDS : accepted.pollAfterSeconds(),
                MIN_POLL_SECONDS, MAX_POLL_SECONDS));
        for (Duration waited = Duration.ZERO; waited.compareTo(MAX_WAIT) < 0; waited = waited.plus(interval)) {
            sleeper.sleep(interval);
            Snapshot snapshot = restClient.get()
                    .uri(URI.create(baseUrl() + accepted.statusUrl()))
                    .headers(this::setToken)
                    .retrieve()
                    .body(Snapshot.class);
            if (snapshot == null || snapshot.status() == null) {
                log.warn("거래 분류 상태 응답이 비었습니다. userId={}, jobId={}", userId, accepted.jobId());
                return null;
            }
            switch (snapshot.status()) {
                case "completed" -> {
                    return snapshot.result();
                }
                case "failed", "cancelled" -> {
                    log.warn("거래 분류 Job 종료. userId={}, jobId={}, status={}, code={}", userId, accepted.jobId(),
                            snapshot.status(), snapshot.error() == null ? null : snapshot.error().code());
                    return null;
                }
                default -> {
                    // queued·running: 계속 조회
                }
            }
        }
        log.warn("거래 분류 응답 시간 초과. userId={}, jobId={}", userId, accepted.jobId());
        return null;
    }

    // 토큰을 다른 호스트로 보내지 않도록 AI 서버 안의 상대 경로만 따라간다
    private static boolean isRelativePath(String url) {
        return url != null && url.startsWith("/") && !url.startsWith("//");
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

    private static String cause(RestClientException e) {
        return e instanceof RestClientResponseException responseError
                ? "HTTP " + responseError.getStatusCode().value() : e.getClass().getSimpleName();
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Accepted(String jobId, String status, String statusUrl, Integer pollAfterSeconds) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Snapshot(String jobId, String status, ClassifyAiResponse result, Error error) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Error(String code) {
    }
}

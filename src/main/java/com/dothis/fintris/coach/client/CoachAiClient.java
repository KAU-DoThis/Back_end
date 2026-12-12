package com.dothis.fintris.coach.client;

import com.dothis.fintris.global.config.properties.AiProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.http.client.ClientHttpRequestFactoryBuilder;
import org.springframework.boot.http.client.HttpClientSettings;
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

// 초불이 대화 (AI 서버 내부 API, FE 비공개). 실패하면 비워서 돌려주고 호출한 쪽이 고정 문장으로 답한다
// AI 서버는 채팅을 Job으로 받는다: POST → 202 접수증 → statusUrl을 폴링 → completed면 result에 text·transfer
@Slf4j
@Component
public class CoachAiClient {

    // AI 레포 app/api/v1/coach_chat.py 기준
    static final String CHAT_PATH = "/internal/ai/coach/chat";
    static final String INTERNAL_TOKEN_HEADER = "X-Internal-Token";
    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(3);
    // 접수·조회 한 번은 금방 끝난다. 전체 대기는 아래 MAX_WAIT로 제한한다
    private static final Duration READ_TIMEOUT = Duration.ofSeconds(10);
    // 사용자가 답을 기다리는 최대 시간. 이전 동기 호출의 40초와 맞춘다
    static final Duration MAX_WAIT = Duration.ofSeconds(40);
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
    public CoachAiClient(AiProperties aiProperties, RestClient.Builder restClientBuilder) {
        this(aiProperties, restClientBuilder.clone()
                .requestFactory(ClientHttpRequestFactoryBuilder.detect()
                        .build(HttpClientSettings.defaults().withTimeouts(CONNECT_TIMEOUT, READ_TIMEOUT)))
                .build(), duration -> Thread.sleep(duration));
    }

    CoachAiClient(AiProperties aiProperties, RestClient restClient, Sleeper sleeper) {
        this.aiProperties = aiProperties;
        this.restClient = restClient;
        this.sleeper = sleeper;
    }

    public Optional<CoachAiResponse> chat(CoachAiRequest request) {
        try {
            CoachAiJob.Accepted accepted = restClient.post()
                    .uri(URI.create(baseUrl() + CHAT_PATH))
                    .contentType(MediaType.APPLICATION_JSON)
                    .headers(this::setToken)
                    .body(request)
                    .retrieve()
                    .body(CoachAiJob.Accepted.class);
            if (accepted == null || accepted.jobId() == null || !isRelativePath(accepted.statusUrl())) {
                log.warn("초불이 AI 접수 응답이 올바르지 않습니다. userId={}", request.userId());
                return Optional.empty();
            }
            return poll(request.userId(), accepted);
        } catch (RestClientException e) {
            log.warn("초불이 AI 호출 실패. userId={}, cause={}", request.userId(), cause(e));
            return Optional.empty();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Optional.empty();
        }
    }

    private Optional<CoachAiResponse> poll(Long userId, CoachAiJob.Accepted accepted) throws InterruptedException {
        Duration interval = pollInterval(accepted.pollAfterSeconds());
        Duration waited = Duration.ZERO;
        while (true) {
            if (waited.plus(interval).compareTo(MAX_WAIT) > 0) {
                log.warn("초불이 AI 응답 시간 초과. userId={}, jobId={}", userId, accepted.jobId());
                cancel(accepted);
                return Optional.empty();
            }
            sleeper.sleep(interval);
            waited = waited.plus(interval);

            CoachAiJob.Snapshot snapshot = restClient.get()
                    .uri(URI.create(baseUrl() + accepted.statusUrl()))
                    .headers(this::setToken)
                    .retrieve()
                    .body(CoachAiJob.Snapshot.class);
            if (snapshot == null || snapshot.status() == null) {
                log.warn("초불이 AI 상태 응답이 비었습니다. userId={}, jobId={}", userId, accepted.jobId());
                return Optional.empty();
            }
            switch (snapshot.status()) {
                case CoachAiJob.COMPLETED -> {
                    return completed(userId, snapshot);
                }
                case CoachAiJob.FAILED, CoachAiJob.CANCELLED -> {
                    String code = snapshot.error() == null ? null : snapshot.error().code();
                    log.warn("초불이 AI Job 종료. userId={}, jobId={}, status={}, code={}",
                            userId, snapshot.jobId(), snapshot.status(), code);
                    return Optional.empty();
                }
                case CoachAiJob.WAITING_FOR_USER -> {
                    // 이어 붙인 입력이 아직 반영 전이면 이전 질문이므로 계속 기다린다
                    if (isApplied(accepted, snapshot)) {
                        Optional<CoachAiResponse> question = question(snapshot.interaction());
                        if (question.isPresent()) {
                            return question;
                        }
                    }
                }
                default -> {
                    // queued·running: 계속 폴링
                }
            }
        }
    }

    private Optional<CoachAiResponse> completed(Long userId, CoachAiJob.Snapshot snapshot) {
        CoachAiResponse result = snapshot.result();
        if (result == null || result.text() == null || result.text().isBlank()) {
            log.warn("초불이 AI 응답이 비었습니다. userId={}, jobId={}", userId, snapshot.jobId());
            return Optional.empty();
        }
        return Optional.of(result);
    }

    // 되묻는 질문은 일반 답처럼 보여 준다. 사용자가 다음 메시지를 보내면 AI가 같은 Job에 이어 받아 다시 계획한다
    private Optional<CoachAiResponse> question(CoachAiJob.Interaction interaction) {
        if (interaction == null || interaction.question() == null || interaction.question().isBlank()) {
            return Optional.empty();
        }
        List<String> options = interaction.options();
        String text = options == null || options.isEmpty()
                ? interaction.question()
                : interaction.question() + "\n(" + String.join(" / ", options) + ")";
        return Optional.of(new CoachAiResponse(text, null));
    }

    private boolean isApplied(CoachAiJob.Accepted accepted, CoachAiJob.Snapshot snapshot) {
        if (accepted.messageSeq() == null) {
            return true;
        }
        return snapshot.appliedInputSeq() != null && snapshot.appliedInputSeq() >= accepted.messageSeq();
    }

    // 기다리다 포기한 Job이 계속 돌면 다음 메시지가 그 Job에 이어 붙으므로 취소해 둔다. 실패해도 무시한다
    private void cancel(CoachAiJob.Accepted accepted) {
        String statusUrl = accepted.statusUrl();
        int queryStart = statusUrl.indexOf('?');
        String cancelUrl = queryStart < 0
                ? statusUrl + "/cancel"
                : statusUrl.substring(0, queryStart) + "/cancel" + statusUrl.substring(queryStart);
        try {
            restClient.post()
                    .uri(URI.create(baseUrl() + cancelUrl))
                    .headers(this::setToken)
                    .retrieve()
                    .toBodilessEntity();
        } catch (RestClientException e) {
            log.warn("초불이 AI Job 취소 실패. jobId={}, cause={}", accepted.jobId(), cause(e));
        }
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

    // 예외 문구에는 AI 서버 응답 본문(사용자가 쓴 문장 포함)이 섞일 수 있어 상태 코드나 예외 종류만 남긴다
    private static String cause(RestClientException e) {
        return e instanceof RestClientResponseException responseError
                ? "HTTP " + responseError.getStatusCode().value() : e.getClass().getSimpleName();
    }
}

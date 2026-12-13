package com.dothis.fintris.coach.client;

import com.dothis.fintris.global.config.properties.AiProperties;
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
import org.springframework.web.util.UriComponentsBuilder;

import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.Executor;

// 초불이 대화 (AI 서버 내부 API, FE 비공개). 실패하면 비워서 돌려주고 호출한 쪽이 고정 문장으로 답한다
// AI 서버는 채팅을 Job으로 받는다: POST → 202 접수증 → statusUrl을 폴링 → completed면 result에 text·transfer
@Slf4j
@Component
public class CoachAiClient {

    // AI 레포 app/api/v1/coach_chat.py 기준
    static final String CHAT_PATH = "/internal/ai/coach/chat";
    static final String JOB_PATH = "/internal/ai/jobs/{jobId}";
    static final String INTERNAL_TOKEN_HEADER = "X-Internal-Token";
    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(3);
    // 접수·조회 한 번은 금방 끝난다. 전체 대기는 아래 MAX_WAIT로 제한한다
    private static final Duration READ_TIMEOUT = Duration.ofSeconds(10);
    // 접수 요청부터 실제로 흐른 시간 기준으로, 이 시간이 지나면 새 조회를 시작하지 않는다. 이전 동기 호출의 40초와 맞춘다
    // 마지막 조회가 늦어지면 READ_TIMEOUT만큼 더 걸릴 수 있어 최악은 약 53초다 (앱 채팅 타임아웃 60초 안)
    static final Duration MAX_WAIT = Duration.ofSeconds(40);
    private static final int MIN_POLL_SECONDS = 1;
    private static final int MAX_POLL_SECONDS = 5;

    public enum Phase {
        RUNNING, // 계속 조회
        DONE,    // reply에 답
        FAILED   // 고정 문장으로 답
    }

    // 조회 한 번의 결과. 진행 중이면 AI가 준 안내 문구와 플랜 단계를 같이 담는다
    public record Progress(Phase phase, String message, CoachAiJob.Plan plan, CoachAiResponse reply) {

        static Progress running(CoachAiJob.Snapshot snapshot) {
            return new Progress(Phase.RUNNING, snapshot.message(), snapshot.plan(), null);
        }

        static Progress done(CoachAiResponse reply) {
            return new Progress(Phase.DONE, null, null, reply);
        }

        static Progress failed() {
            return new Progress(Phase.FAILED, null, null, null);
        }
    }

    // 테스트에서 실제로 기다리지 않고 시간을 흘려볼 수 있도록 뺀다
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
    // 포기한 Job 취소는 사용자 응답을 늦추지 않도록 따로 보낸다
    private final Executor cancelExecutor;

    @Autowired
    public CoachAiClient(AiProperties aiProperties, RestClient.Builder restClientBuilder) {
        this(aiProperties, restClientBuilder.clone()
                .requestFactory(ClientHttpRequestFactoryBuilder.detect()
                        // 리다이렉트로 내부 토큰이 다른 호스트에 가지 않도록 따라가지 않는다 (3xx는 실패로 처리)
                        .build(HttpClientSettings.defaults()
                                .withTimeouts(CONNECT_TIMEOUT, READ_TIMEOUT)
                                .withRedirects(HttpRedirects.DONT_FOLLOW)))
                .build(), SYSTEM_TICKER, task -> Thread.ofVirtual().name("coach-ai-cancel").start(task));
    }

    CoachAiClient(AiProperties aiProperties, RestClient restClient, Ticker ticker, Executor cancelExecutor) {
        this.aiProperties = aiProperties;
        this.restClient = restClient;
        this.ticker = ticker;
        this.cancelExecutor = cancelExecutor;
    }

    // 접수 응답을 서버 안에서 기다렸다가 답 하나로 돌려준다 (POST /coach/room/messages)
    public Optional<CoachAiResponse> chat(CoachAiRequest request) {
        long deadline = ticker.nanoTime() + MAX_WAIT.toNanos();
        Optional<CoachAiJob.Accepted> accepted = submit(request);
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

    // 접수만 하고 바로 돌려준다. 진행 상태는 check로 조회한다
    public Optional<CoachAiJob.Accepted> submit(CoachAiRequest request) {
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
            return Optional.of(accepted);
        } catch (RestClientException e) {
            log.warn("초불이 AI 호출 실패. userId={}, cause={}", request.userId(), cause(e));
            return Optional.empty();
        }
    }

    // 앱이 조회할 때마다 한 번만 묻는다. 상태 URL은 인증한 사용자로 직접 만들어 다른 사람의 Job은 AI가 404로 막는다
    public Progress check(Long userId, String sessionId, String jobId, Long messageSeq) {
        URI statusUri = UriComponentsBuilder.fromUriString(baseUrl())
                .path(JOB_PATH)
                .queryParam("userId", userId)
                .queryParam("sessionId", sessionId)
                .buildAndExpand(jobId)
                .encode()
                .toUri();
        return fetch(userId, jobId, statusUri)
                .map(snapshot -> interpret(userId, messageSeq, snapshot))
                .orElseGet(Progress::failed);
    }

    // 접수·조회 요청에 걸린 시간도 함께 세도록 대기 시간 합이 아니라 실제로 흐른 시간으로 끊는다
    private Optional<CoachAiResponse> poll(Long userId, CoachAiJob.Accepted accepted, long deadline)
            throws InterruptedException {
        Duration interval = pollInterval(accepted.pollAfterSeconds());
        while (true) {
            if (deadline - ticker.nanoTime() < interval.toNanos()) {
                log.warn("초불이 AI 응답 시간 초과. userId={}, jobId={}", userId, accepted.jobId());
                return giveUp(accepted);
            }
            try {
                ticker.sleep(interval);
            } catch (InterruptedException e) {
                giveUp(accepted);
                throw e;
            }

            Optional<CoachAiJob.Snapshot> snapshot =
                    fetch(userId, accepted.jobId(), URI.create(baseUrl() + accepted.statusUrl()));
            if (snapshot.isEmpty()) {
                return giveUp(accepted);
            }
            Progress progress = interpret(userId, accepted.messageSeq(), snapshot.get());
            switch (progress.phase()) {
                case DONE -> {
                    return Optional.of(progress.reply());
                }
                case FAILED -> {
                    return Optional.empty();
                }
                case RUNNING -> {
                    // queued·running: 계속 폴링
                }
            }
        }
    }

    private Optional<CoachAiJob.Snapshot> fetch(Long userId, String jobId, URI statusUri) {
        CoachAiJob.Snapshot snapshot;
        try {
            snapshot = restClient.get()
                    .uri(statusUri)
                    .headers(this::setToken)
                    .retrieve()
                    .body(CoachAiJob.Snapshot.class);
        } catch (RestClientException e) {
            log.warn("초불이 AI 상태 조회 실패. userId={}, jobId={}, cause={}", userId, jobId, cause(e));
            return Optional.empty();
        }
        if (snapshot == null || snapshot.status() == null) {
            log.warn("초불이 AI 상태 응답이 비었습니다. userId={}, jobId={}", userId, jobId);
            return Optional.empty();
        }
        return Optional.of(snapshot);
    }

    private Progress interpret(Long userId, Long messageSeq, CoachAiJob.Snapshot snapshot) {
        return switch (snapshot.status()) {
            case CoachAiJob.COMPLETED -> {
                // 이어 붙인 입력을 반영하기 전에 끝난 Job이면 앞 메시지의 답이라 지금 답으로 쓰지 않는다
                if (isStale(messageSeq, snapshot)) {
                    log.warn("초불이 AI Job이 이번 입력을 반영하지 않고 끝났습니다. userId={}, jobId={}, messageSeq={}, appliedInputSeq={}",
                            userId, snapshot.jobId(), messageSeq, snapshot.appliedInputSeq());
                    yield Progress.failed();
                }
                yield completed(userId, snapshot).map(Progress::done).orElseGet(Progress::failed);
            }
            case CoachAiJob.FAILED, CoachAiJob.CANCELLED -> {
                String code = snapshot.error() == null ? null : snapshot.error().code();
                log.warn("초불이 AI Job 종료. userId={}, jobId={}, status={}, code={}",
                        userId, snapshot.jobId(), snapshot.status(), code);
                yield Progress.failed();
            }
            // 이어 붙인 입력이 아직 반영 전이면 이전 질문이므로 계속 기다린다
            case CoachAiJob.WAITING_FOR_USER -> isApplied(messageSeq, snapshot)
                    ? question(snapshot.interaction()).map(Progress::done).orElseGet(() -> Progress.running(snapshot))
                    : Progress.running(snapshot);
            default -> Progress.running(snapshot);
        };
    }

    private Optional<CoachAiResponse> completed(Long userId, CoachAiJob.Snapshot snapshot) {
        CoachAiResponse result = snapshot.result();
        if (result == null || result.text() == null || result.text().isBlank()) {
            log.warn("초불이 AI 응답이 비었습니다. userId={}, jobId={}", userId, snapshot.jobId());
            return Optional.empty();
        }
        return Optional.of(result);
    }

    // 되묻는 질문은 text에 질문만 두고 선택지는 따로 내린다. FE가 선택지를 누르면 그 글자를 일반 메시지로 보내고,
    // AI가 같은 Job에 이어 받아 다시 계획한다
    private Optional<CoachAiResponse> question(CoachAiJob.Interaction interaction) {
        if (interaction == null || interaction.question() == null || interaction.question().isBlank()) {
            return Optional.empty();
        }
        List<String> choices = interaction.options() == null ? List.of()
                : interaction.options().stream().filter(option -> option != null && !option.isBlank()).toList();
        // 선택지가 없으면 직접 입력밖에 답할 방법이 없으므로 허용으로 본다
        boolean allowFreeText = choices.isEmpty() || !Boolean.FALSE.equals(interaction.allowFreeText());
        return Optional.of(new CoachAiResponse(interaction.question(), null,
                new CoachAiResponse.Question(choices, allowFreeText)));
    }

    private static boolean isApplied(Long messageSeq, CoachAiJob.Snapshot snapshot) {
        if (messageSeq == null) {
            return true;
        }
        return snapshot.appliedInputSeq() != null && snapshot.appliedInputSeq() >= messageSeq;
    }

    // 완료에서는 appliedInputSeq가 없으면 반영된 것으로 보고, 값이 있는데 이번 입력보다 작을 때만 거른다
    private static boolean isStale(Long messageSeq, CoachAiJob.Snapshot snapshot) {
        return messageSeq != null && snapshot.appliedInputSeq() != null
                && snapshot.appliedInputSeq() < messageSeq;
    }

    // 기다리다 포기한 Job이 계속 돌면 다음 메시지가 그 Job에 이어 붙으므로 취소를 보내고 대체 문장으로 답한다
    private Optional<CoachAiResponse> giveUp(CoachAiJob.Accepted accepted) {
        cancelExecutor.execute(() -> cancel(accepted));
        return Optional.empty();
    }

    // 취소가 실패해도 무시한다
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

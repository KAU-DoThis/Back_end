package com.dothis.fintris.product.client;

import com.dothis.fintris.global.config.properties.FssProperties;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import org.springframework.boot.http.client.ClientHttpRequestFactoryBuilder;
import org.springframework.boot.http.client.HttpClientSettings;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;

// 금융감독원 '금융상품 한눈에' 적금 API. 한 번에 100개까지 오고 나머지는 다음 쪽으로 받는다
@Component
public class FssProductClient {

    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(5);
    private static final Duration READ_TIMEOUT = Duration.ofSeconds(30);
    private static final String OK = "000";

    private final FssProperties fssProperties;
    private final RestClient restClient;

    public FssProductClient(FssProperties fssProperties, RestClient.Builder restClientBuilder) {
        this.fssProperties = fssProperties;
        this.restClient = restClientBuilder.clone()
                .baseUrl(fssProperties.getBaseUrl())
                .requestFactory(ClientHttpRequestFactoryBuilder.detect()
                        .build(HttpClientSettings.defaults().withTimeouts(CONNECT_TIMEOUT, READ_TIMEOUT)))
                .build();
    }

    public boolean isConfigured() {
        return fssProperties.getApiKey() != null && !fssProperties.getApiKey().isBlank();
    }

    // topFinGrpNo: 권역 코드 (020000 은행, 030300 저축은행)
    public SavingPage fetchSavings(String topFinGrpNo, int pageNo) {
        Response response;
        try {
            response = restClient.get()
                    .uri(uri -> uri.path("/savingProductsSearch.json")
                            .queryParam("auth", fssProperties.getApiKey())
                            .queryParam("topFinGrpNo", topFinGrpNo)
                            .queryParam("pageNo", pageNo)
                            .build())
                    .accept(MediaType.APPLICATION_JSON)
                    .retrieve()
                    .body(Response.class);
        } catch (RestClientException e) {
            // 인증키가 주소에 들어가므로 원래 예외 메시지는 남기지 않는다
            throw new FssApiException("요청 실패: " + e.getClass().getSimpleName());
        }
        if (response == null || response.result() == null) {
            throw new FssApiException("빈 응답");
        }
        Result result = response.result();
        if (!OK.equals(result.errCd())) {
            throw new FssApiException("오류 " + result.errCd() + " " + result.errMsg());
        }
        return new SavingPage(result.maxPageNo(), nullToEmpty(result.baseList()), nullToEmpty(result.optionList()));
    }

    private static <T> List<T> nullToEmpty(List<T> list) {
        return list == null ? List.of() : list;
    }

    public record SavingPage(int maxPageNo, List<BaseInfo> baseList, List<Option> optionList) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record BaseInfo(
            @JsonProperty("fin_co_no") String finCoNo,
            @JsonProperty("fin_prdt_cd") String finPrdtCd,
            @JsonProperty("kor_co_nm") String korCoNm,
            @JsonProperty("fin_prdt_nm") String finPrdtNm,
            @JsonProperty("join_way") String joinWay,
            @JsonProperty("spcl_cnd") String spclCnd,
            @JsonProperty("join_member") String joinMember,
            @JsonProperty("join_deny") String joinDeny, // 1 제한없음, 2 서민전용, 3 일부제한
            @JsonProperty("max_limit") Long maxLimit,
            @JsonProperty("dcls_strt_day") String dclsStrtDay
    ) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Option(
            @JsonProperty("fin_co_no") String finCoNo,
            @JsonProperty("fin_prdt_cd") String finPrdtCd,
            @JsonProperty("intr_rate_type") String intrRateType, // S 단리, M 복리
            @JsonProperty("rsrv_type") String rsrvType,          // S 정액적립식, F 자유적립식
            @JsonProperty("save_trm") Integer saveTrm,
            @JsonProperty("intr_rate") BigDecimal intrRate,
            @JsonProperty("intr_rate2") BigDecimal intrRate2
    ) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Response(Result result) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Result(
            @JsonProperty("err_cd") String errCd,
            @JsonProperty("err_msg") String errMsg,
            @JsonProperty("max_page_no") int maxPageNo,
            List<BaseInfo> baseList,
            List<Option> optionList
    ) {
    }

    public static class FssApiException extends RuntimeException {
        public FssApiException(String message) {
            super(message);
        }
    }
}

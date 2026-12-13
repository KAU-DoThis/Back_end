package com.dothis.fintris.global.config.properties;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

// 금융감독원 '금융상품 한눈에' Open API (F-24)
@Getter
@Setter
@ConfigurationProperties(prefix = "fss")
public class FssProperties {

    private String baseUrl = "https://finlife.fss.or.kr/finlifeapi";
    private String apiKey; // 없으면 상품을 받지 않는다
}

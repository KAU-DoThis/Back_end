package com.dothis.fintris.global.config.properties;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

// 개발자 계좌 체험(POST /linked-accounts/demo). 실제 계좌 거래가 보이므로 기본은 꺼 둔다
@Getter
@Setter
@ConfigurationProperties(prefix = "demo-link")
public class DemoLinkProperties {

    private boolean enabled = false;
    private Long sourceAccountId; // 체험에 빌려줄 개발자 계좌의 linked_account_id
}

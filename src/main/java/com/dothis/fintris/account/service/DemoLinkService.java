package com.dothis.fintris.account.service;

import com.dothis.fintris.account.code.AccountErrorCode;
import com.dothis.fintris.account.dto.LinkedAccountLinkResponse;
import com.dothis.fintris.account.entity.LinkedAccount;
import com.dothis.fintris.account.entity.LinkedAccountType;
import com.dothis.fintris.account.repository.LinkedAccountRepository;
import com.dothis.fintris.global.config.properties.DemoLinkProperties;
import com.dothis.fintris.global.exception.GeneralException;
import com.dothis.fintris.transaction.service.ManualSyncService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

// 개발자 계좌 체험: 서버 설정으로 켠 동안만 개발자 계좌를 연결해 주고, 거래는 바로 백그라운드 동기화로 채운다
@Service
@RequiredArgsConstructor
public class DemoLinkService {

    private final DemoLinkProperties properties;
    private final LinkedAccountRepository linkedAccountRepository;
    private final LinkedAccountService linkedAccountService;
    private final ManualSyncService manualSyncService;

    public LinkedAccountLinkResponse link(Long userId) {
        if (!properties.isEnabled() || properties.getSourceAccountId() == null) {
            throw GeneralException.of(AccountErrorCode.DEMO_LINK_DISABLED);
        }
        // 빌려줄 계좌는 은행 계좌만 쓴다. 해제됐거나 카드이거나 그 자체가 체험 연동이면 켜져 있어도 쓸 수 없다
        LinkedAccount source = linkedAccountRepository.findByIdAndDeletedAtIsNull(properties.getSourceAccountId())
                .filter(account -> account.getType() == LinkedAccountType.BANK && !account.isDemo())
                .orElseThrow(() -> GeneralException.of(AccountErrorCode.DEMO_LINK_DISABLED));

        LinkedAccountLinkResponse response = linkedAccountService.linkDemo(userId, source);
        manualSyncService.start(userId);
        return response;
    }
}

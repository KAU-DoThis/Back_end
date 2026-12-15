package com.dothis.fintris.devtools;

import com.dothis.fintris.block.dto.BlockResetResponse;
import com.dothis.fintris.block.service.BlockResetService;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

// 개발 서버 시연용: 블록 구성(04) 전으로 되돌려 같은 계정으로 시연을 다시 할 수 있게 한다
// 마이페이지 '블록 구성 초기화'(BlockResetService)와 같은 처리를 쓴다
@Service
@RequiredArgsConstructor
@ConditionalOnProperty(name = "dev-tools.enabled", havingValue = "true")
public class DevOnboardingResetService {

    private final BlockResetService blockResetService;

    public DevOnboardingResetResponse reset(Long userId) {
        BlockResetResponse result = blockResetService.reset(userId);
        return new DevOnboardingResetResponse(result.blocks(), result.transfers(), result.waitingFunds(),
                result.releasedTransactions());
    }
}

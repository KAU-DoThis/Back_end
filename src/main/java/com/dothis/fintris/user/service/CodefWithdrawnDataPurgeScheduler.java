package com.dothis.fintris.user.service;

import com.dothis.fintris.account.service.LinkedAccountService;
import com.dothis.fintris.user.repository.ConsentRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

// 매일 04시 30분에 CODEF 동의를 철회하고 30일이 지난 사용자의 금융 데이터를 지운다 (API 명세 v4 1장 동의 변경·철회)
// 다시 동의했으면 마지막 동의가 철회가 아니므로 지우지 않는다
@Slf4j
@Component
@RequiredArgsConstructor
public class CodefWithdrawnDataPurgeScheduler {

    static final int RETENTION_DAYS = 30;

    private final ConsentRepository consentRepository;
    private final WithdrawnUserPurger withdrawnUserPurger;
    private final LinkedAccountService linkedAccountService;

    @Scheduled(cron = "0 30 4 * * *", zone = "Asia/Seoul")
    public void purgeCodefWithdrawnData() {
        // 동의 시각(consents.created_at)을 서버 기본 시간대로 저장하므로 같은 기준으로 비교한다
        List<Long> userIds = consentRepository.findUserIdsCodefWithdrawnBefore(cutoff(LocalDate.now()));
        int failed = 0;
        for (Long userId : userIds) {
            try {
                unlinkRemaining(userId);
                withdrawnUserPurger.purgeFinancialData(userId);
            } catch (RuntimeException e) {
                failed++;
                log.warn("CODEF 철회 사용자 금융 데이터 삭제 실패: userId={}, type={}", userId, e.getClass().getSimpleName());
            }
        }
        log.info("CODEF 철회 사용자 금융 데이터 삭제를 마쳤습니다. 대상={}, 실패={}", userIds.size(), failed);
    }

    // 탈퇴·철회 때 연동 해제가 실패해 남은 연동을 CODEF에서 해제한 뒤 지운다. 해제 실패는 지우는 걸 막지 않는다
    private void unlinkRemaining(Long userId) {
        try {
            linkedAccountService.unlinkAll(userId);
        } catch (RuntimeException e) {
            log.warn("삭제 전 연동 해제 실패: userId={}, type={}", userId, e.getClass().getSimpleName());
        }
    }

    // 오늘이 기준일(탈퇴·철회한 날) + 30일이면 지운다. 안내한 삭제 예정일과 같은 날이 되도록 하루 단위로 자른다
    static LocalDateTime cutoff(LocalDate today) {
        return today.minusDays(RETENTION_DAYS - 1).atStartOfDay();
    }
}

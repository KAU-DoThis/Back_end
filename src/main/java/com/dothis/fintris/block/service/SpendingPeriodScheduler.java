package com.dothis.fintris.block.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.ZoneId;

// 매일 00:01에 기간이 끝난 사용형 블록을 이번 달로 넘긴다 (F-04)
// 서버가 꺼져 있던 사이에 달이 바뀌었을 수 있어서 서버가 뜰 때도 한 번 돈다
@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "block.period-scheduler.enabled", havingValue = "true", matchIfMissing = true)
public class SpendingPeriodScheduler {

    private static final ZoneId KST = ZoneId.of("Asia/Seoul");

    private final SpendingPeriodService spendingPeriodService;

    @EventListener(ApplicationReadyEvent.class)
    public void rollOnStartup() {
        roll();
    }

    @Scheduled(cron = "0 1 0 * * *", zone = "Asia/Seoul")
    public void roll() {
        try {
            int rolled = spendingPeriodService.rollEnded(LocalDate.now(KST));
            log.info("사용형 블록 기간을 넘겼습니다. 블록 수={}", rolled);
        } catch (RuntimeException e) {
            // 충돌 등으로 실패하면 다음 실행 때 다시 넘긴다
            log.warn("사용형 블록 기간 넘기기 중 예외가 발생했습니다. type={}", e.getClass().getSimpleName());
        }
    }
}

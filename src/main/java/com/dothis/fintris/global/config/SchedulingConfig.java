package com.dothis.fintris.global.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

// 정기 동기화를 끄더라도(SYNC_SCHEDULER_ENABLED=false) 탈퇴 정리·절약 확정 같은 다른 예약 작업은 돌아야 한다
@Configuration
@EnableScheduling
public class SchedulingConfig {
}

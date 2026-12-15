package com.dothis.fintris.block.service;

import com.dothis.fintris.notification.entity.NotificationType;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class BlockResetServiceTest {

    @Test
    void 블록이나_나눌_돈을_여는_알림만_지울_대상으로_고른다() {
        assertThat(BlockResetService.blockNotificationTypes())
                .contains(NotificationType.BURN_RATE, NotificationType.FIXED_SHORTAGE, NotificationType.GOAL_ACHIEVED,
                        NotificationType.EXTRA_INCOME, NotificationType.SAVING_CONFIRMED)
                .doesNotContain(NotificationType.CONTEXT_QUESTION, NotificationType.REPORT,
                        NotificationType.DAILY_GUIDE, NotificationType.OVER_ALLOCATED);
    }
}

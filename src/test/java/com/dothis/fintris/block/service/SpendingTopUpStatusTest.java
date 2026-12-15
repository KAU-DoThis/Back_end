package com.dothis.fintris.block.service;

import com.dothis.fintris.block.entity.BlockStatus;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;

// 사용형 상태 판정에 기간 중 채운 돈을 넣는다 (QA: 생활비 100% 남았는데 위험)
class SpendingTopUpStatusTest {

    private static final LocalDate START = LocalDate.of(2026, 12, 1);
    private static final LocalDate END = LocalDate.of(2026, 12, 31);
    private static final LocalDate DAY_16 = LocalDate.of(2026, 12, 16);

    private static BlockStatus judge(Long monthlyAmount, long balance, long spent) {
        return BlockStatusJudge.spending(balance, BlockStatusService.allocatedWithTopUp(monthlyAmount, balance, spent),
                START, END, DAY_16, spent).status();
    }

    @Test
    @DisplayName("월 금액보다 많이 썼어도 나눌 돈으로 채워 남은 돈이 넉넉하면 안전")
    void toppedUpIsSafe() {
        // 월 50만 중 60만을 쓰고 65만을 채움 → 125만 중 48% 사용, 경과율 52%
        assertThat(BlockStatusService.allocatedWithTopUp(500_000L, 650_000, 600_000)).isEqualTo(1_250_000L);
        assertThat(judge(500_000L, 650_000, 600_000)).isEqualTo(BlockStatus.SAFE);
    }

    @Test
    @DisplayName("채우지 않았으면 지금처럼 월 금액으로 판정한다")
    void notToppedUpKeepsMonthlyAmount() {
        // 월 50만 중 40만 사용, 남은 10만 → 80% 사용, 경과율 52% → 위험
        assertThat(BlockStatusService.allocatedWithTopUp(500_000L, 100_000, 400_000)).isEqualTo(500_000L);
        assertThat(judge(500_000L, 100_000, 400_000)).isEqualTo(BlockStatus.DANGER);
    }

    @Test
    @DisplayName("월 금액이 없으면 그대로 넘긴다 (판정에서 잔액 + 쓴 돈을 쓴다)")
    void noMonthlyAmount() {
        assertThat(BlockStatusService.allocatedWithTopUp(null, 100_000, 50_000)).isNull();
    }
}

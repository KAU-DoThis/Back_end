package com.dothis.fintris.coach.service;

import com.dothis.fintris.block.dto.BlockResponse;
import com.dothis.fintris.block.entity.BlockStatus;
import com.dothis.fintris.coach.entity.Mood;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class MoodCalculatorTest {

    static BlockResponse block(BlockStatus status) {
        return new BlockResponse(1L, null, "생활비", null, null, 0, null, null, false, null, null, null, null,
                null, status, status.getLabel(), null, 0, null, 0L, List.of());
    }

    private static MoodCalculator.Result calculate(BlockStatus... statuses) {
        return MoodCalculator.calculate(Arrays.stream(statuses).map(MoodCalculatorTest::block).toList());
    }

    @Test
    void 블록이_없으면_중간() {
        assertThat(calculate()).isEqualTo(new MoodCalculator.Result(50, Mood.NEUTRAL));
    }

    @Test
    void 모두_안전이면_행복() {
        assertThat(calculate(BlockStatus.SAFE, BlockStatus.SAFE)).isEqualTo(new MoodCalculator.Result(100, Mood.HAPPY));
    }

    @Test
    void 주의_하나는_아직_행복() {
        assertThat(calculate(BlockStatus.SAFE, BlockStatus.CAUTION)).isEqualTo(new MoodCalculator.Result(85, Mood.HAPPY));
    }

    @Test
    void 블록이_많아도_위험_하나면_중간() {
        assertThat(calculate(BlockStatus.SAFE, BlockStatus.SAFE, BlockStatus.SAFE, BlockStatus.SAFE, BlockStatus.DANGER))
                .isEqualTo(new MoodCalculator.Result(70, Mood.NEUTRAL));
    }

    @Test
    void 위험_둘이면_걱정() {
        assertThat(calculate(BlockStatus.DANGER, BlockStatus.DANGER)).isEqualTo(new MoodCalculator.Result(40, Mood.WORRIED));
    }

    @Test
    void 위험_셋이면_슬픔() {
        assertThat(calculate(BlockStatus.DANGER, BlockStatus.DANGER, BlockStatus.DANGER))
                .isEqualTo(new MoodCalculator.Result(10, Mood.SAD));
    }

    @Test
    void 점수는_0_아래로_내려가지_않는다() {
        assertThat(calculate(BlockStatus.DANGER, BlockStatus.DANGER, BlockStatus.DANGER, BlockStatus.DANGER))
                .isEqualTo(new MoodCalculator.Result(0, Mood.SAD));
    }

    @Test
    void 경고를_무시했으면_점수와_관계없이_분노() {
        assertThat(MoodCalculator.calculate(List.of(block(BlockStatus.SAFE)), true))
                .isEqualTo(new MoodCalculator.Result(100, Mood.ANGRY));
    }
}

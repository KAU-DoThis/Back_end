package com.dothis.fintris.coach.service;

import com.dothis.fintris.block.dto.BlockResponse;
import com.dothis.fintris.block.entity.BlockStatus;
import com.dothis.fintris.coach.entity.Mood;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class CoachGreetingTest {

    private static BlockResponse block(String name, BlockStatus status) {
        return new BlockResponse(1L, null, name, null, null, 0, null, null, false, null, null, null, null,
                null, status, status.getLabel(), null, 0, null, 0L, List.of());
    }

    @Test
    void 블록이_없으면_블록부터_만들자고_한다() {
        assertThat(CoachGreeting.of(Mood.NEUTRAL, List.of())).isEqualTo(CoachGreeting.NO_BLOCK);
    }

    @Test
    void 기분이_좋으면_블록_이름_없이_인사한다() {
        assertThat(CoachGreeting.of(Mood.HAPPY, List.of(block("생활비", BlockStatus.CAUTION))))
                .isEqualTo(CoachGreeting.HAPPY);
    }

    @Test
    void 위험_블록을_주의_블록보다_먼저_말한다() {
        List<BlockResponse> blocks = List.of(block("여행", BlockStatus.CAUTION), block("생활비", BlockStatus.DANGER),
                block("월세", BlockStatus.DANGER));

        assertThat(CoachGreeting.of(Mood.WORRIED, blocks))
                .isEqualTo("생활비 블록이 많이 줄었어요. 다른 블록에서 조금 옮겨 볼까요?");
        assertThat(CoachGreeting.of(Mood.SAD, blocks))
                .isEqualTo("위험한 블록이 여러 개예요. 생활비 블록부터 같이 정리해 봐요.");
    }

    @Test
    void 경고를_무시했으면_블록_이름_없이_속도를_말한다() {
        assertThat(CoachGreeting.of(Mood.ANGRY, List.of(block("생활비", BlockStatus.SAFE))))
                .isEqualTo(CoachGreeting.ANGRY);
    }

    @Test
    void 나쁜_블록이_없으면_기본_인사() {
        assertThat(CoachGreeting.of(Mood.NEUTRAL, List.of(block("생활비", BlockStatus.SAFE))))
                .isEqualTo(CoachGreeting.DEFAULT);
    }
}

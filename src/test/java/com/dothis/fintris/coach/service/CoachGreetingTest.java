package com.dothis.fintris.coach.service;

import com.dothis.fintris.block.dto.BlockResponse;
import com.dothis.fintris.block.entity.BlockStatus;
import com.dothis.fintris.coach.entity.Mood;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class CoachGreetingTest {

    private static BlockResponse block(String name, BlockStatus status) {
        return block(1L, name, status);
    }

    private static BlockResponse block(Long blockId, String name, BlockStatus status) {
        return new BlockResponse(blockId, null, name, null, null, 0, null, null, false, null, null, null, null,
                null, status, status.getLabel(), null, 0, null, 0L, List.of());
    }

    @Test
    void 블록이_없으면_블록부터_만들자고_한다() {
        assertThat(CoachGreeting.of(Mood.NEUTRAL, List.of(), null)).isEqualTo(CoachGreeting.NO_BLOCK);
    }

    @Test
    void 기분이_좋으면_블록_이름_없이_인사한다() {
        assertThat(CoachGreeting.of(Mood.HAPPY, List.of(block("생활비", BlockStatus.CAUTION)), null))
                .isEqualTo(CoachGreeting.HAPPY);
    }

    @Test
    void 위험_블록을_주의_블록보다_먼저_말한다() {
        List<BlockResponse> blocks = List.of(block("여행", BlockStatus.CAUTION), block("생활비", BlockStatus.DANGER),
                block("월세", BlockStatus.DANGER));

        assertThat(CoachGreeting.of(Mood.WORRIED, blocks, null))
                .isEqualTo("생활비 블록이 많이 줄었어요. 다른 블록에서 조금 옮겨 볼까요?");
        assertThat(CoachGreeting.of(Mood.SAD, blocks, null))
                .isEqualTo("위험한 블록이 여러 개예요. 생활비 블록부터 같이 정리해 봐요.");
    }

    @Test
    void 경고를_무시했으면_그_블록_이름으로_속도를_말한다() {
        List<BlockResponse> blocks = List.of(block(1L, "생활비", BlockStatus.DANGER), block(2L, "카페", BlockStatus.SAFE));

        assertThat(CoachGreeting.of(Mood.ANGRY, blocks, 2L))
                .isEqualTo("카페 블록, 경고 받고 나서 쓰는 속도가 더 빨라졌어요! 이번 주는 같이 줄여 봐요.");
        assertThat(CoachGreeting.of(Mood.ANGRY, blocks, 99L)).isEqualTo(CoachGreeting.ANGRY_NO_BLOCK);
    }

    @Test
    void 나쁜_블록이_없으면_기본_인사() {
        assertThat(CoachGreeting.of(Mood.NEUTRAL, List.of(block("생활비", BlockStatus.SAFE)), null))
                .isEqualTo(CoachGreeting.DEFAULT);
    }
}

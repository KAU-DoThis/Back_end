package com.dothis.fintris.coach.service;

import com.dothis.fintris.block.dto.BlockResponse;
import com.dothis.fintris.block.entity.BlockStatus;
import com.dothis.fintris.coach.entity.Mood;

import java.util.Comparator;
import java.util.List;
import java.util.Optional;

// 초불이의 방 첫 인사. 입장이 느려지지 않도록 AI를 부르지 않고 기분에 맞는 문장 틀을 쓴다
// 기분이 나쁘면 상태가 가장 나쁜 블록(위험 > 주의, 같으면 화면 순서) 이름을 넣어 바로 이야기를 이어 가게 한다
// TBD(기획): 문장은 기획이 정하면 바꾼다
public final class CoachGreeting {

    static final String DEFAULT = "안녕하세요! 오늘은 뭘 도와드릴까요?";
    static final String NO_BLOCK = "아직 블록이 없네요. 블록부터 같이 만들어 볼까요?";
    static final String HAPPY = "블록들이 다 잘 버티고 있어요! 오늘은 뭘 도와드릴까요?";
    static final String NEUTRAL = "%s 블록이 조금 빠듯해요. 같이 살펴볼까요?";
    static final String WORRIED = "%s 블록이 많이 줄었어요. 다른 블록에서 조금 옮겨 볼까요?";
    static final String SAD = "위험한 블록이 여러 개예요. %s 블록부터 같이 정리해 봐요.";
    // 경고를 무시한 블록 이름을 넣는다. 블록을 못 찾으면 이름 없이 말한다
    static final String ANGRY = "%s 블록, 경고 받고 나서 쓰는 속도가 더 빨라졌어요! 이번 주는 같이 줄여 봐요.";
    static final String ANGRY_NO_BLOCK = "경고 받고 나서 쓰는 속도가 더 빨라졌어요! 이번 주는 같이 줄여 봐요.";

    private CoachGreeting() {
    }

    // warnedBlockId: 경고를 무시한 블록 (분노일 때만)
    public static String of(Mood mood, List<BlockResponse> blocks, Long warnedBlockId) {
        if (blocks.isEmpty()) {
            return NO_BLOCK;
        }
        if (mood == Mood.HAPPY) {
            return HAPPY;
        }
        if (mood == Mood.ANGRY) {
            return blocks.stream()
                    .filter(block -> block.blockId() != null && block.blockId().equals(warnedBlockId))
                    .findFirst()
                    .map(block -> ANGRY.formatted(block.name()))
                    .orElse(ANGRY_NO_BLOCK);
        }
        Optional<String> worst = worstBlockName(blocks);
        if (worst.isEmpty()) {
            return DEFAULT;
        }
        return switch (mood) {
            case NEUTRAL -> NEUTRAL.formatted(worst.get());
            case WORRIED -> WORRIED.formatted(worst.get());
            case SAD -> SAD.formatted(worst.get());
            default -> DEFAULT;
        };
    }

    private static Optional<String> worstBlockName(List<BlockResponse> blocks) {
        return blocks.stream()
                .filter(block -> block.status() == BlockStatus.DANGER || block.status() == BlockStatus.CAUTION)
                .min(Comparator.comparingInt(block -> block.status() == BlockStatus.DANGER ? 0 : 1))
                .map(BlockResponse::name);
    }
}

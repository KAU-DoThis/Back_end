package com.dothis.fintris.coach.service;

import com.dothis.fintris.block.dto.BlockResponse;
import com.dothis.fintris.block.entity.BlockStatus;
import com.dothis.fintris.coach.entity.Mood;

import java.util.List;

// 초불이 기분 점수(0~100). 블록 상태로 감점한다
// 평균을 내면 블록이 많을 때 위험 블록 하나가 묻히므로, 100점에서 주의·위험 블록마다 뺀다
public final class MoodCalculator {

    static final int FULL_SCORE = 100;
    static final int NO_BLOCK_SCORE = 50;
    static final int CAUTION_PENALTY = 15;
    static final int DANGER_PENALTY = 30;

    private MoodCalculator() {
    }

    public record Result(int score, Mood mood) {
    }

    // ignoredWarning: 경고를 무시했으면 점수는 그대로 두고 기분만 분노로 바꾼다
    public static Result calculate(List<BlockResponse> blocks, boolean ignoredWarning) {
        Result result = calculate(blocks);
        return ignoredWarning ? new Result(result.score(), Mood.ANGRY) : result;
    }

    static Result calculate(List<BlockResponse> blocks) {
        if (blocks.isEmpty()) {
            return of(NO_BLOCK_SCORE);
        }
        int score = FULL_SCORE;
        for (BlockResponse block : blocks) {
            if (block.status() == BlockStatus.CAUTION) {
                score -= CAUTION_PENALTY;
            } else if (block.status() == BlockStatus.DANGER) {
                score -= DANGER_PENALTY;
            }
        }
        return of(Math.max(score, 0));
    }

    private static Result of(int score) {
        Mood mood;
        if (score >= 80) {
            mood = Mood.HAPPY;
        } else if (score >= 50) {
            mood = Mood.NEUTRAL;
        } else if (score >= 20) {
            mood = Mood.WORRIED;
        } else {
            mood = Mood.SAD;
        }
        return new Result(score, mood);
    }
}

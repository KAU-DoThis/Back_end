package com.dothis.fintris.coach.entity;

// 초불이 기분. 앱은 이 값으로 애니메이션을 고르고, AI 서버는 말투 배경으로 쓴다
public enum Mood {
    HAPPY,
    NEUTRAL,
    WORRIED,
    SAD,
    ANGRY // 특수: 소진 속도 경고를 받고도 더 쓸 때. 점수와 관계없이 이 기분이 된다
}

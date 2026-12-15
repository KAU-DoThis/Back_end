package com.dothis.fintris.coach.client;

import com.dothis.fintris.block.dto.BlockResponse;
import com.dothis.fintris.home.dto.HomeResponse;
import com.dothis.fintris.saving.dto.SavingGoalResponse;
import com.dothis.fintris.waitingfund.dto.WaitingFundResponse;

import java.util.List;

// Spring → AI 서버. AI가 백엔드에 블록을 직접 조회하기 전까지는 블록·나눌 돈 정보를 매번 같이 보낸다
// sessionId: 방에 들어올 때 발급. AI 서버가 이 값으로 이번 대화를 묶어 기록한다
// transactionCoverage·transactions·categories·savingGoals: 쓴 돈 조회와 절약 목표 제안에 쓰는 자료 (CoachFinanceSnapshot)
// dailyGuide: 홈 "오늘 쓸 수 있는 돈"과 같은 값. 기본 블록 기간이 없으면 null. AI는 이 값을 그대로 말한다
// mood: 백엔드가 블록 상태로 정한 초불이 기분. AI는 말투 배경으로만 쓴다 (type은 소문자 happy·neutral·worried·sad·angry)
// requestId: 메시지마다 새로 만드는 멱등 키(1~128자). 같은 키로 다시 보내면 AI가 기존 Job을 돌려준다
public record CoachAiRequest(
        Long userId,
        String sessionId,
        String requestId,
        String text,
        List<BlockResponse> blocks,
        List<WaitingFundResponse> waitingFunds,
        AiMood mood,
        CoachFinanceSnapshot.Coverage transactionCoverage,
        List<CoachFinanceSnapshot.Transaction> transactions,
        List<CoachFinanceSnapshot.Category> categories,
        List<SavingGoalResponse> savingGoals,
        HomeResponse.DailyGuide dailyGuide
) {

    public record AiMood(String type) {
    }
}

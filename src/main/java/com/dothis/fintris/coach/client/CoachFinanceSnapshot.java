package com.dothis.fintris.coach.client;

import com.dothis.fintris.saving.dto.SavingGoalResponse;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

// 초불이 채팅 요청에 같이 보내는 소비 자료 (AI 레포 app/schemas/finance.py의 FinanceFields와 맞춘다)
// AI는 이 자료로만 쓴 돈 조회(get_transactions·analyze_spending)와 절약 목표 제안(get_categories·get_saving_goals)을 한다
// 목록이 null이면 "안 보냄", 빈 목록이면 "없음"으로 본다
public record CoachFinanceSnapshot(
        Coverage transactionCoverage,
        List<Transaction> transactions,
        List<Category> categories,
        List<SavingGoalResponse> savingGoals
) {

    // 보낸 거래의 기간(KST 날짜, 양끝 포함). 기간 안 거래를 모두 보냈으면 complete=true
    public record Coverage(LocalDate from, LocalDate to, boolean complete) {
    }

    public record Category(Long categoryId, String code, String name, String type) {
    }

    public record CategoryRef(Long categoryId, String code, String name) {
    }

    public record BlockRef(Long blockId, String name) {
    }

    public record DutchPay(long myShare) {
    }

    // Jackson이 is로 시작하는 boolean 이름에서 is를 떼지 않게 이름을 직접 적는다
    public record Transaction(
            Long transactionId,
            LocalDateTime occurredAt,
            long amount,
            String direction,
            String merchantOrPayee,
            String accountType,
            CategoryRef category,
            String status,
            String classifiedBy,
            String contextTag,
            boolean excluded,
            @JsonProperty("isCanceled") boolean isCanceled,
            @JsonProperty("isOwnAccountTransfer") boolean isOwnAccountTransfer,
            DutchPay dutchPay,
            BlockRef block
    ) {
    }
}

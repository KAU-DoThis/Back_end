package com.dothis.fintris.saving.code;

import com.dothis.fintris.global.api.code.BaseErrorCode;
import lombok.AllArgsConstructor;
import lombok.Getter;
import org.springframework.http.HttpStatus;

@Getter
@AllArgsConstructor
public enum SavingSuggestionErrorCode implements BaseErrorCode {
    SAVING_SUGGESTION_NOT_FOUND(HttpStatus.NOT_FOUND, "SAVING_SUGGESTION_NOT_FOUND", "절약 후보를 찾을 수 없습니다."),
    SAVING_SUGGESTION_FORBIDDEN(HttpStatus.FORBIDDEN, "SAVING_SUGGESTION_FORBIDDEN", "다른 사용자의 절약 후보에는 접근할 수 없습니다."),
    SAVING_SUGGESTION_INVALID_STATUS(HttpStatus.BAD_REQUEST, "SAVING_SUGGESTION_INVALID_STATUS",
            "관심 없음(DISMISSED) 또는 되돌리기(PENDING)만 바꿀 수 있습니다."),
    SAVING_SUGGESTION_GOAL_SET(HttpStatus.CONFLICT, "SAVING_SUGGESTION_GOAL_SET", "이미 절약 목표로 만든 후보입니다.");

    private final HttpStatus httpStatus;
    private final String code;
    private final String message;
}

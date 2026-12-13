package com.dothis.fintris.notification.entity;

import lombok.AllArgsConstructor;
import lombok.Getter;

// 알림 종류 (v4 9장). 분류와 긴급 여부는 종류로 정한다
@Getter
@AllArgsConstructor
public enum NotificationType {
    CONTEXT_QUESTION(NotificationCategory.QUESTION, false, RefTarget.QUESTION),
    DAILY_GUIDE(NotificationCategory.NEWS, false, RefTarget.NONE),
    FIXED_SHORTAGE(NotificationCategory.WARNING, true, RefTarget.BLOCK), // 고정지출 납부 부족은 긴급 (F-22)
    BURN_RATE(NotificationCategory.WARNING, false, RefTarget.BLOCK),
    MONTH_END_SHORTAGE(NotificationCategory.WARNING, false, RefTarget.BLOCK),
    GOAL_BEHIND(NotificationCategory.WARNING, false, RefTarget.BLOCK),
    OVER_ALLOCATED(NotificationCategory.WARNING, false, RefTarget.NONE),
    SAVING_CONFIRMED(NotificationCategory.NEWS, false, RefTarget.WAITING_FUND),
    GOAL_ACHIEVED(NotificationCategory.NEWS, false, RefTarget.BLOCK),
    GOAL_EXPIRED(NotificationCategory.NEWS, false, RefTarget.BLOCK),
    REGULAR_INCOME(NotificationCategory.NEWS, false, RefTarget.WAITING_FUND),
    EXTRA_INCOME(NotificationCategory.NEWS, false, RefTarget.WAITING_FUND),
    REPORT(NotificationCategory.NEWS, false, RefTarget.NONE);

    private final NotificationCategory category;
    private final boolean urgent;
    private final RefTarget refTarget;

    // refId가 가리키는 것. 알림을 만드는 쪽은 이 대상의 id를 refId로 넘긴다
    public enum RefTarget {
        BLOCK,
        QUESTION,     // 맥락 질문 questionId
        WAITING_FUND, // 나눌 돈 waitingFundId
        NONE
    }
}

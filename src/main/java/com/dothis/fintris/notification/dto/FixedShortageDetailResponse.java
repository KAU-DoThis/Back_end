package com.dothis.fintris.notification.dto;

import com.dothis.fintris.block.entity.BlockColor;
import com.dothis.fintris.block.entity.BlockStatus;
import com.dothis.fintris.notification.entity.NotificationType;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

// API 명세 v4 9장 이상 징후 상세 (고정지출 납부 부족). 금액은 모두 서버 계산, 볼 때마다 지금 잔액으로 다시 계산한다
@Schema(description = "고정지출 납부 부족 상세")
public record FixedShortageDetailResponse(
        @Schema(example = "305") Long notificationId,
        @Schema(example = "FIXED_SHORTAGE") NotificationType type,
        @Schema(example = "true") boolean urgent,
        Block block,
        @Schema(description = "다음 납부일(오늘 포함). 그 달에 없는 날이면 말일", example = "2026-12-25") LocalDate payDate,
        @Schema(description = "납부일까지 남은 일수. 당일이면 0", example = "2") long daysLeft,
        @Schema(example = "550000") long payAmount,
        @Schema(description = "이번 달 이미 낸 금액", example = "0") long paidThisMonth,
        @Schema(description = "모자란 금액 = 납부액 - 이번 달 낸 금액 - 블록 잔액. 다 채웠으면 0", example = "42000") long shortage,
        @Schema(description = "지금 나눌 돈 합계", example = "10000") long waitingFundTotal,
        @Schema(description = "블록 상태 이유 문장", example = "12월 25일 납부까지 42,000원이 모자라요. 다른 블록에서 옮겨 와야 해요.")
        String reason,
        @Schema(description = "옮기기 제안. /blocks/simulate에 그대로 넣는다. 옮길 블록이 없거나 다 채웠으면 null")
        SuggestedTransfer suggestedTransfer,
        @Schema(description = "FILL_FROM_OTHER(다른 블록에서 채우기, suggestedTransfer 있을 때) · "
                + "ALLOCATE_WAITING_FUND(나눌 돈 배분, 나눌 돈이 있을 때)")
        List<String> actions,
        @Schema(example = "2026-12-23T09:00:00") LocalDateTime calculatedAt
) implements NotificationDetailResponse {

    public record Block(
            @Schema(example = "3") Long blockId,
            @Schema(example = "월세") String name,
            @Schema(example = "508000") long balance,
            @Schema(description = "블록 색 코드 I·O·T·S·Z·J·L", example = "L") BlockColor color,
            @Schema(example = "DANGER") BlockStatus status,
            @Schema(description = "물 높이(%), capacity가 없으면 null", example = "92") Integer fillRate
    ) {
    }

    @Schema(description = "사용형 블록 중 잔액이 가장 많은 블록(없으면 목표형)에서 모자란 만큼, 그 블록 잔액까지만")
    public record SuggestedTransfer(
            @Schema(example = "1") Long fromBlockId,
            @Schema(example = "생활비") String fromBlockName,
            @Schema(example = "3") Long toBlockId,
            @Schema(example = "42000") long amount
    ) {
    }
}

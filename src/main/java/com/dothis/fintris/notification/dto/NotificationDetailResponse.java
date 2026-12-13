package com.dothis.fintris.notification.dto;

import io.swagger.v3.oas.annotations.media.Schema;

// 알림 상세 (v4 9장). type에 따라 모양이 다르다: BURN_RATE → BurnRateDetailResponse, FIXED_SHORTAGE → FixedShortageDetailResponse
@Schema(oneOf = {BurnRateDetailResponse.class, FixedShortageDetailResponse.class})
public sealed interface NotificationDetailResponse permits BurnRateDetailResponse, FixedShortageDetailResponse {
}

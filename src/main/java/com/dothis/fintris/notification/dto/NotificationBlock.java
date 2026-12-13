package com.dothis.fintris.notification.dto;

import com.dothis.fintris.block.entity.Block;
import com.dothis.fintris.block.entity.BlockColor;
import com.dothis.fintris.block.entity.BlockStatus;
import com.dothis.fintris.block.service.BlockCalculator;
import com.dothis.fintris.block.service.BlockStatusJudge;
import io.swagger.v3.oas.annotations.media.Schema;

// 알림에 같이 내리는 블록 모양. 비커를 그릴 때 쓴다
@Schema(description = "알림이 가리키는 블록. 지금 값으로 준다")
public record NotificationBlock(
        @Schema(example = "1") Long blockId,
        @Schema(description = "블록 색 코드 I·O·T·S·Z·J·L", example = "I") BlockColor color,
        @Schema(example = "CAUTION") BlockStatus status,
        @Schema(description = "물 높이(%) = 잔액 ÷ capacity, 0~100. capacity가 없으면 null", example = "63") Integer fillRate
) {

    public static NotificationBlock of(Block block, BlockStatusJudge.Judgement judgement) {
        return new NotificationBlock(block.getId(), block.colorOrDefault(),
                judgement == null ? null : judgement.status(),
                BlockCalculator.fillRate(block.getBalance(), BlockCalculator.capacity(block)));
    }
}

package com.dothis.fintris.block.service;

import com.dothis.fintris.block.entity.Block;
import com.dothis.fintris.block.entity.BlockType;
import com.dothis.fintris.block.repository.BlockRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.List;

// 기간이 끝난 사용형 블록을 이번 달(1일~말일)로 넘긴다 (F-04)
// 넘기지 않으면 남은 일수가 0이 되어 오늘 쓸 수 있는 돈이 0원으로 나온다
@Service
@RequiredArgsConstructor
public class SpendingPeriodService {

    private final BlockRepository blockRepository;

    @Transactional
    public int rollEnded(LocalDate today) {
        List<Block> ended = blockRepository.findAllByTypeAndDeletedAtIsNullAndDueDateBefore(BlockType.SPENDING, today);
        int rolled = 0;
        for (Block block : ended) {
            if (block.rollSpendingPeriod(today)) {
                rolled++;
            }
        }
        return rolled;
    }
}

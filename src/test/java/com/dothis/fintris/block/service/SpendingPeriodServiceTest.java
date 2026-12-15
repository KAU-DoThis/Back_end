package com.dothis.fintris.block.service;

import com.dothis.fintris.block.entity.Block;
import com.dothis.fintris.block.entity.BlockType;
import com.dothis.fintris.block.repository.BlockRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;

// F-04 사용형 블록 기간 넘기기 (QA 10·17행)
@ExtendWith(MockitoExtension.class)
class SpendingPeriodServiceTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 12, 16);

    @Mock BlockRepository blockRepository;
    @InjectMocks SpendingPeriodService spendingPeriodService;

    private Block block(BlockType type, LocalDate start, LocalDate due, long balance) {
        return Block.builder().type(type).name("생활비").balance(balance)
                .startDate(start).dueDate(due).build();
    }

    @Test
    @DisplayName("11월에 끝난 사용형 블록은 12월 1일~31일로 넘어가고 잔액은 그대로다")
    void rollsEndedSpendingBlockToCurrentMonth() {
        Block living = block(BlockType.SPENDING, LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 30), 800_000);
        given(blockRepository.findAllByTypeAndDeletedAtIsNullAndDueDateBefore(BlockType.SPENDING, TODAY))
                .willReturn(List.of(living));

        int rolled = spendingPeriodService.rollEnded(TODAY);

        assertThat(rolled).isEqualTo(1);
        assertThat(living.getStartDate()).isEqualTo(LocalDate.of(2026, 12, 1));
        assertThat(living.getDueDate()).isEqualTo(LocalDate.of(2026, 12, 31));
        assertThat(living.getBalance()).isEqualTo(800_000);
    }

    @Test
    @DisplayName("여러 달 지난 블록도 오늘이 속한 달로 바로 넘어간다")
    void skipsMissedMonths() {
        Block living = block(BlockType.SPENDING, LocalDate.of(2026, 9, 1), LocalDate.of(2026, 9, 30), 0);

        assertThat(living.rollSpendingPeriod(TODAY)).isTrue();
        assertThat(living.getStartDate()).isEqualTo(LocalDate.of(2026, 12, 1));
        assertThat(living.getDueDate()).isEqualTo(LocalDate.of(2026, 12, 31));
    }

    @Test
    @DisplayName("기간이 남은 사용형 블록과 목표형 블록은 그대로 둔다")
    void keepsOngoingAndOtherTypes() {
        Block ongoing = block(BlockType.SPENDING, LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31), 0);
        Block lastDay = block(BlockType.SPENDING, LocalDate.of(2026, 12, 1), TODAY, 0);
        Block goal = block(BlockType.GOAL, LocalDate.of(2026, 1, 1), LocalDate.of(2026, 11, 30), 0);

        assertThat(ongoing.rollSpendingPeriod(TODAY)).isFalse();
        assertThat(lastDay.rollSpendingPeriod(TODAY)).isFalse();
        assertThat(goal.rollSpendingPeriod(TODAY)).isFalse();
        assertThat(goal.getDueDate()).isEqualTo(LocalDate.of(2026, 11, 30));
    }
}

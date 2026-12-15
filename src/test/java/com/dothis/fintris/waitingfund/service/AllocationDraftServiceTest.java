package com.dothis.fintris.waitingfund.service;

import com.dothis.fintris.block.entity.Block;
import com.dothis.fintris.block.entity.BlockRule;
import com.dothis.fintris.block.entity.BlockStatus;
import com.dothis.fintris.block.entity.BlockType;
import com.dothis.fintris.block.repository.BlockRepository;
import com.dothis.fintris.block.service.BlockStatusJudge;
import com.dothis.fintris.block.service.BlockStatusService;
import com.dothis.fintris.block.simulation.BlockSimulationService;
import com.dothis.fintris.category.entity.Category;
import com.dothis.fintris.category.entity.CategoryType;
import com.dothis.fintris.global.exception.GeneralException;
import com.dothis.fintris.saving.entity.SavingGoal;
import com.dothis.fintris.saving.entity.SavingGoalStatus;
import com.dothis.fintris.saving.repository.SavingGoalRepository;
import com.dothis.fintris.user.entity.AuthProvider;
import com.dothis.fintris.user.entity.User;
import com.dothis.fintris.waitingfund.code.WaitingFundErrorCode;
import com.dothis.fintris.waitingfund.client.AllocationAiRequest;
import com.dothis.fintris.waitingfund.dto.AllocationDraftResponse;
import com.dothis.fintris.waitingfund.entity.WaitingFund;
import com.dothis.fintris.waitingfund.entity.WaitingFundSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AllocationDraftServiceTest {

    private static final Long USER_ID = 1L;
    private static final Long FUND_ID = 12L;
    private static final LocalDate TODAY = LocalDate.now(ZoneId.of("Asia/Seoul"));

    @Mock BlockSimulationService blockSimulationService;
    @Mock BlockRepository blockRepository;
    @Mock BlockStatusService blockStatusService;
    @Mock SavingGoalRepository savingGoalRepository;
    @InjectMocks AllocationDraftService service;

    private final User user = User.builder().email("user@example.com").authProvider(AuthProvider.EMAIL).build();
    private final Map<Long, BlockStatusJudge.Judgement> statuses = new HashMap<>();

    private WaitingFund fund(WaitingFundSource source, long amount) {
        WaitingFund fund = WaitingFund.builder().user(user).source(source).label("절약분")
                .amount(amount).originalAmount(amount).build();
        ReflectionTestUtils.setField(fund, "id", FUND_ID);
        when(blockSimulationService.findOwnedFund(USER_ID, FUND_ID)).thenReturn(fund);
        return fund;
    }

    private Block block(long id, BlockType type, String name, long balance, Long targetAmount, boolean isDefault,
                        int order, BlockStatus status, long shortfall) {
        Block block = Block.builder().user(user).type(type).name(name).balance(balance).targetAmount(targetAmount)
                .isDefault(isDefault).displayOrder(order).startDate(TODAY.withDayOfMonth(1)).dueDate(TODAY.plusMonths(6))
                .rule(new BlockRule(null, null, null, null, null, null, null)).build();
        ReflectionTestUtils.setField(block, "id", id);
        ReflectionTestUtils.setField(block, "version", id * 10);
        statuses.put(id, new BlockStatusJudge.Judgement(status, null, null));
        lenient().when(blockSimulationService.shortfall(eq(block), any())).thenReturn(shortfall);
        return block;
    }

    private void givenBlocks(Block... blocks) {
        when(blockRepository.findAllByUser_IdAndDeletedAtIsNullOrderByDisplayOrderAsc(USER_ID))
                .thenReturn(List.of(blocks));
        when(blockStatusService.judgeAll(any())).thenReturn(statuses);
    }

    private SavingGoal confirmedGoal(String categoryName, long saving) {
        Category category = Category.builder().code("FOOD").name(categoryName)
                .categoryType(CategoryType.EXPENSE).displayOrder(1).build();
        SavingGoal goal = SavingGoal.builder().user(user).category(category).baseAmount(100_000).targetAmount(50_000)
                .startDate(TODAY.minusDays(40)).endDate(TODAY.minusDays(10)).status(SavingGoalStatus.ACTIVE).build();
        goal.confirm(100_000 - saving, 2, saving, FUND_ID, LocalDateTime.now());
        return goal;
    }

    @Test
    void 절약분은_목표별_절약액과_안내를_주고_부족한_블록부터_채운_뒤_남는_돈은_목표형에_넣는다() {
        fund(WaitingFundSource.SAVING, 87_000);
        givenBlocks(
                block(1, BlockType.SPENDING, "생활비", 500_000, null, true, 1, BlockStatus.SAFE, 0),
                block(2, BlockType.FIXED, "통신비", 60_000, null, false, 2, BlockStatus.SAFE, 0),
                block(3, BlockType.GOAL, "저축", 1_000_000, 5_000_000L, false, 3, BlockStatus.SAFE, 0),
                block(4, BlockType.GOAL, "여행", 300_000, 1_000_000L, false, 4, BlockStatus.CAUTION, 50_000));
        when(savingGoalRepository.findAllByWaitingFundIdOrderByIdAsc(FUND_ID))
                .thenReturn(List.of(confirmedGoal("배달", 52_000), confirmedGoal("카페", 35_000)));

        AllocationDraftResponse draft = service.getDraft(USER_ID, FUND_ID);

        assertThat(draft.waitingFund().waitingFundId()).isEqualTo(FUND_ID);
        assertThat(draft.breakdown()).containsExactly(
                new AllocationDraftResponse.BreakdownItem("배달", 52_000),
                new AllocationDraftResponse.BreakdownItem("카페", 35_000));
        assertThat(draft.note()).isEqualTo(AllocationDraftService.SAVING_NOTE);
        assertThat(draft.targets())
                .extracting(AllocationDraftResponse.Target::blockId, AllocationDraftResponse.Target::title,
                        AllocationDraftResponse.Target::caption, AllocationDraftResponse.Target::canReceive,
                        AllocationDraftResponse.Target::suggestedAmount, AllocationDraftResponse.Target::version)
                .containsExactly(
                        tuple(4L, "여행", "이번 달 50,000원 부족", true, 50_000L, 40L),
                        tuple(3L, "저축", "목표 5,000,000원 · 20%", true, 37_000L, 30L),
                        tuple(1L, "생활비에 그냥 두기", "남는 만큼 생활비로", true, 0L, 10L),
                        tuple(2L, "통신비", "이번 달 납부액을 채웠어요", false, 0L, 20L));
    }

    @Test
    void AI_제안_자료는_블록_상태와_부족액과_넣을_수_있는지를_싣고_추천값을_대체값으로_둔다() {
        fund(WaitingFundSource.EXTRA_INCOME, 87_000);
        givenBlocks(
                block(1, BlockType.SPENDING, "생활비", 500_000, null, true, 1, BlockStatus.SAFE, 0),
                block(2, BlockType.FIXED, "통신비", 60_000, null, false, 2, BlockStatus.SAFE, 0),
                block(4, BlockType.GOAL, "여행", 300_000, 1_000_000L, false, 4, BlockStatus.CAUTION, 50_000));

        AllocationDraftService.ProposalInput input = service.proposalInput(USER_ID, FUND_ID, "req-1");

        assertThat(input.fundAmount()).isEqualTo(87_000);
        assertThat(input.request().userId()).isEqualTo(USER_ID);
        assertThat(input.request().requestId()).isEqualTo("req-1");
        assertThat(input.request().waitingFund()).isEqualTo(new AllocationAiRequest.Fund(FUND_ID, 87_000, "절약분"));
        assertThat(input.request().blocks())
                .extracting(AllocationAiRequest.AiBlock::blockId, AllocationAiRequest.AiBlock::type,
                        AllocationAiRequest.AiBlock::status, AllocationAiRequest.AiBlock::isDefault,
                        AllocationAiRequest.AiBlock::shortfallAmount, AllocationAiRequest.AiBlock::allocationAllowed)
                .containsExactly(
                        tuple(4L, "GOAL", "CAUTION", false, 50_000L, true),
                        tuple(1L, "SPENDING", "SAFE", true, null, true),
                        tuple(2L, "FIXED", "SAFE", false, null, false));
        assertThat(input.receivableBlockIds()).containsExactlyInAnyOrder(1L, 4L);
        assertThat(input.fallback()).containsExactly(Map.entry(4L, 50_000L));
    }

    @Test
    void 절약분이_아니면_내역과_안내가_없고_기본_블록은_넣기로_보인다() {
        fund(WaitingFundSource.REGULAR_INCOME, 100_000);
        givenBlocks(block(1, BlockType.SPENDING, "생활비", 500_000, null, true, 1, BlockStatus.SAFE, 0));

        AllocationDraftResponse draft = service.getDraft(USER_ID, FUND_ID);

        assertThat(draft.breakdown()).isEmpty();
        assertThat(draft.note()).isNull();
        assertThat(draft.targets()).singleElement()
                .satisfies(target -> {
                    assertThat(target.title()).isEqualTo("생활비에 넣기");
                    assertThat(target.suggestedAmount()).isZero();
                });
        verify(savingGoalRepository, never()).findAllByWaitingFundIdOrderByIdAsc(any());
    }

    @Test
    void 추가_입금은_따로_모아둔_이유를_안내한다() {
        fund(WaitingFundSource.EXTRA_INCOME, 100_000);
        givenBlocks();

        assertThat(service.getDraft(USER_ID, FUND_ID).note()).isEqualTo(AllocationDraftService.EXTRA_INCOME_NOTE);
    }

    @Test
    void 다_채운_목표에는_넣지_않고_넣을_곳이_없으면_남은_돈을_미리_채우지_않는다() {
        fund(WaitingFundSource.SAVING, 30_000);
        givenBlocks(block(5, BlockType.GOAL, "여행", 1_000_000, 1_000_000L, false, 1, BlockStatus.SAFE, 0));
        when(savingGoalRepository.findAllByWaitingFundIdOrderByIdAsc(FUND_ID)).thenReturn(List.of());

        AllocationDraftResponse.Target target = service.getDraft(USER_ID, FUND_ID).targets().getFirst();

        assertThat(target.canReceive()).isFalse();
        assertThat(target.caption()).isEqualTo("목표를 다 채웠어요");
        assertThat(target.suggestedAmount()).isZero();
    }

    @Test
    void 부족액이_나눌_돈보다_크면_나눌_돈만큼만_채운다() {
        fund(WaitingFundSource.REGULAR_INCOME, 30_000);
        givenBlocks(
                block(6, BlockType.FIXED, "월세", 100_000, null, false, 1, BlockStatus.DANGER, 400_000),
                block(7, BlockType.GOAL, "여행", 0, 1_000_000L, false, 2, BlockStatus.CAUTION, 100_000));

        List<AllocationDraftResponse.Target> targets = service.getDraft(USER_ID, FUND_ID).targets();

        assertThat(targets).extracting(AllocationDraftResponse.Target::blockId,
                        AllocationDraftResponse.Target::caption, AllocationDraftResponse.Target::suggestedAmount)
                .containsExactly(tuple(6L, "납부액 400,000원 부족", 30_000L), tuple(7L, "이번 달 100,000원 부족", 0L));
    }

    @Test
    void 다_나눈_나눌_돈은_열지_않는다() {
        fund(WaitingFundSource.SAVING, 0);

        assertThatThrownBy(() -> service.getDraft(USER_ID, FUND_ID))
                .isInstanceOf(GeneralException.class)
                .extracting(e -> ((GeneralException) e).getCode())
                .isEqualTo(WaitingFundErrorCode.WAITING_FUND_NOT_FOUND);
    }
}

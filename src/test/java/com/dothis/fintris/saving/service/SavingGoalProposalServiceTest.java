package com.dothis.fintris.saving.service;

import com.dothis.fintris.category.entity.Category;
import com.dothis.fintris.category.entity.CategoryType;
import com.dothis.fintris.category.repository.CategoryRepository;
import com.dothis.fintris.coach.dto.SavingGoalProposalCard;
import com.dothis.fintris.global.exception.GeneralException;
import com.dothis.fintris.saving.code.SavingGoalErrorCode;
import com.dothis.fintris.saving.code.SavingSuggestionErrorCode;
import com.dothis.fintris.saving.dto.SavingGoalDraftResponse;
import com.dothis.fintris.saving.entity.SavingGoalStatus;
import com.dothis.fintris.saving.entity.SavingSuggestion;
import com.dothis.fintris.saving.entity.SuggestionReason;
import com.dothis.fintris.saving.entity.SuggestionStatus;
import com.dothis.fintris.saving.repository.SavingGoalRepository;
import com.dothis.fintris.saving.repository.SavingSuggestionRepository;
import com.dothis.fintris.saving.service.SavingGoalProposalService.Failure;
import com.dothis.fintris.saving.service.SavingGoalProposalService.Result;
import com.dothis.fintris.user.entity.AuthProvider;
import com.dothis.fintris.user.entity.User;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SavingGoalProposalServiceTest {

    private static final Long USER_ID = 1L;
    private static final LocalDate TODAY = LocalDate.now(ZoneId.of("Asia/Seoul"));

    @Mock CategoryRepository categoryRepository;
    @Mock SavingGoalRepository savingGoalRepository;
    @Mock SavingSuggestionRepository savingSuggestionRepository;
    @Mock SavingGoalService savingGoalService;
    @InjectMocks SavingGoalProposalService service;

    private final Category taxi = Category.builder().code("TRANSPORT").name("택시")
            .categoryType(CategoryType.EXPENSE).displayOrder(1).build();

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(taxi, "id", 4L);
        lenient().when(categoryRepository.findById(4L)).thenReturn(Optional.of(taxi));
        lenient().when(categoryRepository.findByCode("TRANSPORT")).thenReturn(Optional.of(taxi));
        lenient().when(savingSuggestionRepository.findAllByUser_IdAndBaseMonth(eq(USER_ID), anyString()))
                .thenReturn(List.of());
    }

    private void lastMonth(long amount, long count) {
        when(savingGoalService.spent(eq(USER_ID), eq(4L), any(), any())).thenReturn(new SpentStats(amount, count));
    }

    @Test
    @DisplayName("지난달 2회 이상이면 횟수를 2/3로 줄이는 목표를 만들고, 금액은 1회 평균으로 계산한다")
    void countTarget() {
        lastMonth(84_000, 6);

        Result result = service.propose(USER_ID, 4L, null, 1_000L);

        SavingGoalProposalCard card = result.card();
        assertThat(card.type()).isEqualTo("SAVING_GOAL_PROPOSAL");
        assertThat(card.categoryId()).isEqualTo(4L);
        assertThat(card.categoryName()).isEqualTo("택시");
        assertThat(card.targetCount()).isEqualTo(4);
        assertThat(card.targetAmount()).isEqualTo(56_000);
        assertThat(card.lastMonthAmount()).isEqualTo(84_000);
        assertThat(card.lastMonthCount()).isEqualTo(6);
        assertThat(card.averageAmount()).isEqualTo(14_000);
        assertThat(card.expectedSaving()).isEqualTo(28_000);
        assertThat(card.startDate()).isEqualTo(TODAY);
        assertThat(card.endDate()).isEqualTo(TODAY.plusMonths(1).minusDays(1));
        assertThat(card.suggestionId()).isNull();
    }

    @Test
    @DisplayName("지난달 1회 이하면 AI가 준 금액이 지난달 지출보다 작을 때만 금액 목표로 쓴다")
    void amountTargetFromAi() {
        lastMonth(50_000, 1);

        Result result = service.propose(USER_ID, 4L, null, 30_000L);

        assertThat(result.card().targetCount()).isNull();
        assertThat(result.card().targetAmount()).isEqualTo(30_000);
        assertThat(result.card().expectedSaving()).isEqualTo(20_000);
    }

    @Test
    @DisplayName("AI 금액이 지난달 지출 이상이거나 없으면 아낄 돈이 없어 카드를 만들지 않는다")
    void noExpectedSaving() {
        lastMonth(50_000, 1);

        assertThat(service.propose(USER_ID, 4L, null, 50_000L).failure()).isEqualTo(Failure.NO_EXPECTED_SAVING);
        assertThat(service.propose(USER_ID, 4L, null, null).failure()).isEqualTo(Failure.NO_EXPECTED_SAVING);
    }

    @Test
    @DisplayName("categoryId가 없으면 categoryCode로 찾고, 같은 카테고리의 대기 중인 후보 ID를 붙인다")
    void byCodeWithSuggestion() {
        lastMonth(84_000, 6);
        SavingSuggestion pending = SavingSuggestion.builder().category(taxi).baseMonth(YearMonth.from(TODAY).toString())
                .reason(SuggestionReason.INCREASED).action("6회 → 4회로 줄이기").baseAmount(84_000)
                .expectedSaving(28_000).build();
        ReflectionTestUtils.setField(pending, "id", 21L);
        when(savingSuggestionRepository.findAllByUser_IdAndBaseMonth(USER_ID, YearMonth.from(TODAY).toString()))
                .thenReturn(List.of(pending));

        Result result = service.propose(USER_ID, null, "TRANSPORT", null);

        assertThat(result.card().categoryId()).isEqualTo(4L);
        assertThat(result.card().suggestionId()).isEqualTo(21L);
    }

    @Test
    @DisplayName("이미 관심 없음으로 넘긴 후보는 붙이지 않는다")
    void dismissedSuggestionIgnored() {
        lastMonth(84_000, 6);
        SavingSuggestion dismissed = SavingSuggestion.builder().category(taxi).baseMonth(YearMonth.from(TODAY).toString())
                .reason(SuggestionReason.INCREASED).action("6회 → 4회로 줄이기").baseAmount(84_000)
                .expectedSaving(28_000).build();
        dismissed.changeStatus(SuggestionStatus.DISMISSED);
        when(savingSuggestionRepository.findAllByUser_IdAndBaseMonth(USER_ID, YearMonth.from(TODAY).toString()))
                .thenReturn(List.of(dismissed));

        assertThat(service.propose(USER_ID, 4L, null, null).card().suggestionId()).isNull();
    }

    @Test
    @DisplayName("진행 중인 같은 카테고리 목표가 있거나, 없는 카테고리·이체 카테고리면 카드를 만들지 않는다")
    void failures() {
        when(savingGoalRepository.existsByUser_IdAndCategory_IdAndStatus(USER_ID, 4L, SavingGoalStatus.ACTIVE))
                .thenReturn(true);
        Category transfer = Category.builder().code("PERSONAL_TRANSFER").name("개인 송금").categoryType(CategoryType.TRANSFER)
                .displayOrder(1).build();
        when(categoryRepository.findById(9L)).thenReturn(Optional.of(transfer));

        assertThat(service.propose(USER_ID, 4L, null, null).failure()).isEqualTo(Failure.ALREADY_ACTIVE);
        assertThat(service.propose(USER_ID, 9L, null, null).failure()).isEqualTo(Failure.CATEGORY_NOT_FOUND);
        assertThat(service.propose(USER_ID, 99L, null, null).failure()).isEqualTo(Failure.CATEGORY_NOT_FOUND);
        assertThat(service.propose(USER_ID, null, null, null).failure()).isEqualTo(Failure.CATEGORY_NOT_FOUND);
    }

    private SavingSuggestion suggestionOf(Long ownerId) {
        User owner = User.builder().email("user@example.com").authProvider(AuthProvider.EMAIL).build();
        ReflectionTestUtils.setField(owner, "id", ownerId);
        SavingSuggestion suggestion = SavingSuggestion.builder().user(owner).category(taxi)
                .baseMonth(YearMonth.from(TODAY).toString()).reason(SuggestionReason.INCREASED)
                .action("6회 → 4회로 줄이기").baseAmount(84_000).expectedSaving(28_000).build();
        ReflectionTestUtils.setField(suggestion, "id", 21L);
        return suggestion;
    }

    @Test
    @DisplayName("설정 화면 초기값은 초불이 제안 카드와 같은 계산이다")
    void draftMatchesProposal() {
        lastMonth(84_000, 6);
        SavingGoalProposalCard card = service.propose(USER_ID, 4L, null, null).card();

        SavingGoalDraftResponse draft = service.draft(USER_ID, 4L, null);

        assertThat(draft).isEqualTo(new SavingGoalDraftResponse(card.categoryId(), card.categoryName(),
                card.targetCount(), card.targetAmount(), card.startDate(), card.endDate(), card.suggestionId(),
                card.lastMonthAmount(), card.lastMonthCount(), card.averageAmount(), card.expectedSaving()));
    }

    @Test
    @DisplayName("suggestionId로 부르면 그 후보의 카테고리와 ID를 쓰고, 지난달 2회 미만이면 추천 목표를 비운다")
    void draftBySuggestionWithoutCountTarget() {
        lastMonth(50_000, 1);
        when(savingSuggestionRepository.findById(21L)).thenReturn(Optional.of(suggestionOf(USER_ID)));

        SavingGoalDraftResponse draft = service.draft(USER_ID, null, 21L);

        assertThat(draft.categoryId()).isEqualTo(4L);
        assertThat(draft.suggestionId()).isEqualTo(21L);
        assertThat(draft.lastMonthAmount()).isEqualTo(50_000);
        assertThat(draft.targetCount()).isNull();
        assertThat(draft.targetAmount()).isNull();
        assertThat(draft.expectedSaving()).isNull();
    }

    @Test
    @DisplayName("남의 후보면 403, 진행 중인 목표가 있으면 409, 소비 카테고리가 아니면 404")
    void draftFailures() {
        when(savingSuggestionRepository.findById(21L)).thenReturn(Optional.of(suggestionOf(2L)));
        assertThatThrownBy(() -> service.draft(USER_ID, null, 21L)).isInstanceOf(GeneralException.class)
                .extracting("code").isEqualTo(SavingSuggestionErrorCode.SAVING_SUGGESTION_FORBIDDEN);

        when(savingGoalRepository.existsByUser_IdAndCategory_IdAndStatus(USER_ID, 4L, SavingGoalStatus.ACTIVE))
                .thenReturn(true);
        assertThatThrownBy(() -> service.draft(USER_ID, 4L, null)).isInstanceOf(GeneralException.class)
                .extracting("code").isEqualTo(SavingGoalErrorCode.SAVING_GOAL_DUPLICATE_CATEGORY);

        assertThatThrownBy(() -> service.draft(USER_ID, null, null)).isInstanceOf(GeneralException.class)
                .extracting("code").isEqualTo(SavingGoalErrorCode.SAVING_GOAL_CATEGORY_NOT_FOUND);
    }
}

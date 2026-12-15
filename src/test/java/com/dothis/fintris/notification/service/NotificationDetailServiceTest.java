package com.dothis.fintris.notification.service;

import com.dothis.fintris.block.entity.Block;
import com.dothis.fintris.block.entity.BlockRule;
import com.dothis.fintris.block.entity.BlockStatus;
import com.dothis.fintris.block.entity.BlockType;
import com.dothis.fintris.block.repository.BlockRepository;
import com.dothis.fintris.block.service.BlockStatusJudge;
import com.dothis.fintris.block.service.BlockStatusService;
import com.dothis.fintris.global.exception.GeneralException;
import com.dothis.fintris.notification.code.NotificationDetailErrorCode;
import com.dothis.fintris.notification.dto.BurnRateDetailResponse;
import com.dothis.fintris.notification.dto.FixedShortageDetailResponse;
import com.dothis.fintris.notification.entity.Notification;
import com.dothis.fintris.notification.entity.NotificationType;
import com.dothis.fintris.notification.repository.NotificationRepository;
import com.dothis.fintris.saving.dto.SavingSuggestionListResponse;
import com.dothis.fintris.saving.entity.SuggestionStatus;
import com.dothis.fintris.saving.service.SavingSuggestionService;
import com.dothis.fintris.transaction.repository.CategorySpent;
import com.dothis.fintris.transaction.repository.TransactionRepository;
import com.dothis.fintris.user.entity.AuthProvider;
import com.dothis.fintris.user.entity.User;
import com.dothis.fintris.waitingfund.repository.WaitingFundRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class NotificationDetailServiceTest {

    private static final Long USER_ID = 1L;

    @Mock NotificationRepository notificationRepository;
    @Mock BlockRepository blockRepository;
    @Mock TransactionRepository transactionRepository;
    @Mock BlockStatusService blockStatusService;
    @Mock SavingSuggestionService savingSuggestionService;
    @Mock WaitingFundRepository waitingFundRepository;
    @InjectMocks NotificationDetailService service;

    private User user() {
        User user = User.builder().email("user@example.com").authProvider(AuthProvider.EMAIL).build();
        ReflectionTestUtils.setField(user, "id", USER_ID);
        return user;
    }

    private void given(NotificationType type, Long refId) {
        User user = user();
        Notification notification = Notification.builder().user(user).type(type).title("알림").refId(refId).build();
        when(notificationRepository.findById(301L)).thenReturn(Optional.of(notification));
    }

    @Test
    @DisplayName("소진 속도·고정지출 부족이 아닌 알림은 상세가 없다")
    void noDetailForOtherTypes() {
        given(NotificationType.REPORT, null);

        assertThatThrownBy(() -> service.getDetail(USER_ID, 301L))
                .isInstanceOf(GeneralException.class)
                .extracting(e -> ((GeneralException) e).getCode())
                .isEqualTo(NotificationDetailErrorCode.NOTIFICATION_NO_DETAIL);
    }

    @Test
    @DisplayName("고정지출 부족이면 모자란 금액과, 잔액이 가장 많은 사용형 블록에서 옮기자는 제안을 준다")
    void fixedShortage() {
        given(NotificationType.FIXED_SHORTAGE, 3L);
        User user = user();
        LocalDate payDate = LocalDate.now(java.time.ZoneId.of("Asia/Seoul")).plusDays(2);
        Block rent = Block.builder().id(3L).user(user).type(BlockType.FIXED).name("월세").balance(508_000L)
                .rule(new BlockRule(null, null, null, payDate.getDayOfMonth(), 550_000L, null, null)).build();
        Block living = Block.builder().id(1L).user(user).type(BlockType.SPENDING).name("생활비").balance(30_000L).build();
        Block food = Block.builder().id(2L).user(user).type(BlockType.SPENDING).name("식비").balance(200_000L).build();
        Block trip = Block.builder().id(4L).user(user).type(BlockType.GOAL).name("여행").balance(900_000L).build();
        when(blockRepository.findByIdAndDeletedAtIsNull(3L)).thenReturn(Optional.of(rent));
        when(blockRepository.findAllByUser_IdAndDeletedAtIsNullOrderByDisplayOrderAsc(USER_ID))
                .thenReturn(List.of(living, rent, food, trip));
        when(blockStatusService.judge(rent)).thenReturn(
                new BlockStatusJudge.Judgement(BlockStatus.DANGER, "납부액 부족", "42,000원이 모자라요."));
        when(waitingFundRepository.sumAmountByUserId(USER_ID)).thenReturn(10_000L);

        FixedShortageDetailResponse detail = (FixedShortageDetailResponse) service.getDetail(USER_ID, 301L);

        assertThat(detail.shortage()).isEqualTo(42_000L);
        assertThat(detail.payDate()).isEqualTo(payDate);
        assertThat(detail.daysLeft()).isEqualTo(2);
        assertThat(detail.suggestedTransfer())
                .isEqualTo(new FixedShortageDetailResponse.SuggestedTransfer(2L, "식비", 3L, 42_000L));
        assertThat(detail.actions()).containsExactly("FILL_FROM_OTHER", "ALLOCATE_WAITING_FUND");
    }

    @Test
    @DisplayName("블록이 지워졌으면 404")
    void blockGone() {
        given(NotificationType.BURN_RATE, 10L);
        when(blockRepository.findByIdAndDeletedAtIsNull(10L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.getDetail(USER_ID, 301L))
                .isInstanceOf(GeneralException.class)
                .extracting(e -> ((GeneralException) e).getCode())
                .isEqualTo(NotificationDetailErrorCode.NOTIFICATION_BLOCK_GONE);
    }

    @Test
    @DisplayName("많이 더 쓴 카테고리에 절약 후보가 있으면 그 id를 주고, 없거나 관심 없음이면 절약 목표 만들기를 뺀다")
    void savingSuggestionOfTopIncrease() {
        given(NotificationType.BURN_RATE, 10L);
        Block living = Block.builder().id(10L).user(user()).type(BlockType.SPENDING).name("생활비")
                .balance(500_000L).dueDate(LocalDate.now().plusDays(9)).build();
        when(blockRepository.findByIdAndDeletedAtIsNull(10L)).thenReturn(Optional.of(living));
        when(transactionRepository.sumBlockSpentByCategory(eq(10L), any(), any()))
                .thenReturn(List.of(new CategorySpent(2L, "DELIVERY_DINING", "배달/외식", 4L, 120_000L)));
        when(savingSuggestionService.getSuggestions(USER_ID)).thenReturn(new SavingSuggestionListResponse(List.of(
                new SavingSuggestionListResponse.Item(21L,
                        new SavingSuggestionListResponse.CategoryItem(2L, "DELIVERY_DINING", "배달/외식"),
                        null, null, null, 0, null, 0, SuggestionStatus.PENDING)), List.of()));

        BurnRateDetailResponse detail = (BurnRateDetailResponse) service.getDetail(USER_ID, 301L);

        assertThat(detail.savingSuggestionId()).isEqualTo(21L);
        assertThat(detail.actions()).containsExactly("FILL_FROM_OTHER", "CREATE_SAVING_GOAL");
        assertThat(detail.advice()).startsWith("배달/외식에 평소보다 120,000원 더 썼어요.");

        // 관심 없음으로 둔 후보는 권하지 않는다
        when(savingSuggestionService.getSuggestions(USER_ID)).thenReturn(new SavingSuggestionListResponse(List.of(
                new SavingSuggestionListResponse.Item(21L,
                        new SavingSuggestionListResponse.CategoryItem(2L, "DELIVERY_DINING", "배달/외식"),
                        null, null, null, 0, null, 0, SuggestionStatus.DISMISSED)), List.of()));

        BurnRateDetailResponse noSuggestion = (BurnRateDetailResponse) service.getDetail(USER_ID, 301L);

        assertThat(noSuggestion.savingSuggestionId()).isNull();
        assertThat(noSuggestion.actions()).containsExactly("FILL_FROM_OTHER");
    }
}

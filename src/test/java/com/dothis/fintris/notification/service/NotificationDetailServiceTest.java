package com.dothis.fintris.notification.service;

import com.dothis.fintris.block.entity.Block;
import com.dothis.fintris.block.entity.BlockType;
import com.dothis.fintris.block.repository.BlockRepository;
import com.dothis.fintris.block.service.BlockStatusService;
import com.dothis.fintris.global.exception.GeneralException;
import com.dothis.fintris.notification.code.NotificationDetailErrorCode;
import com.dothis.fintris.notification.dto.BurnRateDetailResponse;
import com.dothis.fintris.notification.entity.Notification;
import com.dothis.fintris.notification.entity.NotificationType;
import com.dothis.fintris.notification.repository.NotificationRepository;
import com.dothis.fintris.saving.dto.SavingSuggestionListResponse;
import com.dothis.fintris.saving.service.SavingSuggestionService;
import com.dothis.fintris.transaction.repository.CategorySpent;
import com.dothis.fintris.transaction.repository.TransactionRepository;
import com.dothis.fintris.user.entity.AuthProvider;
import com.dothis.fintris.user.entity.User;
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
    @DisplayName("소진 속도가 아닌 알림은 상세가 없다")
    void noDetailForOtherTypes() {
        given(NotificationType.REPORT, null);

        assertThatThrownBy(() -> service.getDetail(USER_ID, 301L))
                .isInstanceOf(GeneralException.class)
                .extracting(e -> ((GeneralException) e).getCode())
                .isEqualTo(NotificationDetailErrorCode.NOTIFICATION_NO_DETAIL);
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
    @DisplayName("많이 더 쓴 카테고리에 절약 후보가 있으면 그 id를 주고, 없으면 절약 목표 만들기를 뺀다")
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
                        null, null, null, 0, null, 0, null)), List.of()));

        BurnRateDetailResponse detail = service.getDetail(USER_ID, 301L);

        assertThat(detail.savingSuggestionId()).isEqualTo(21L);
        assertThat(detail.actions()).containsExactly("FILL_FROM_OTHER", "CREATE_SAVING_GOAL");
        assertThat(detail.advice()).startsWith("배달/외식에 평소보다 120,000원 더 썼어요.");

        when(savingSuggestionService.getSuggestions(USER_ID)).thenReturn(new SavingSuggestionListResponse(List.of(), List.of()));

        BurnRateDetailResponse noSuggestion = service.getDetail(USER_ID, 301L);

        assertThat(noSuggestion.savingSuggestionId()).isNull();
        assertThat(noSuggestion.actions()).containsExactly("FILL_FROM_OTHER");
    }
}

package com.dothis.fintris.notification.service;

import com.dothis.fintris.block.entity.Block;
import com.dothis.fintris.block.entity.BlockRule;
import com.dothis.fintris.block.entity.BlockStatus;
import com.dothis.fintris.block.entity.BlockType;
import com.dothis.fintris.block.repository.BlockRepository;
import com.dothis.fintris.block.service.BlockStatusJudge;
import com.dothis.fintris.block.service.BlockStatusService;
import com.dothis.fintris.notification.entity.NotificationType;
import com.dothis.fintris.notification.repository.NotificationRepository;
import com.dothis.fintris.notification.repository.NotificationSettingRepository;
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
import java.time.ZoneId;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class FixedShortageDetectorTest {

    private static final Long USER_ID = 1L;
    private static final String REASON = "납부까지 42,000원이 모자라요. 다른 블록에서 옮겨 와야 해요.";

    @Mock BlockRepository blockRepository;
    @Mock BlockStatusService blockStatusService;
    @Mock NotificationRepository notificationRepository;
    @Mock NotificationSettingRepository notificationSettingRepository;
    @Mock NotificationService notificationService;
    @InjectMocks FixedShortageDetector detector;

    private final User user = user();

    private static User user() {
        User user = User.builder().email("user@example.com").authProvider(AuthProvider.EMAIL).build();
        ReflectionTestUtils.setField(user, "id", USER_ID);
        return user;
    }

    // 이틀 뒤가 납부일인 월세 블록
    private Block rent(BlockRule.Alerts alerts, BlockStatus status) {
        int payDay = LocalDate.now(ZoneId.of("Asia/Seoul")).plusDays(2).getDayOfMonth();
        Block rent = Block.builder().id(5L).user(user).type(BlockType.FIXED).name("월세").balance(508_000L)
                .rule(new BlockRule(null, null, null, payDay, 550_000L, null, alerts)).build();
        when(blockRepository.findAllByUser_IdAndTypeAndDeletedAtIsNullOrderByDisplayOrderAsc(USER_ID, BlockType.FIXED))
                .thenReturn(List.of(rent));
        if (alerts == null || !Boolean.FALSE.equals(alerts.shortageBefore3Days())) {
            when(blockStatusService.judge(rent)).thenReturn(new BlockStatusJudge.Judgement(status, "납부액 부족", REASON));
        }
        return rent;
    }

    @Test
    @DisplayName("납부 3일 전 이내에 나눌 돈으로도 못 채우면(위험) 긴급 알림을 남긴다")
    void notifiesWhenDanger() {
        Block rent = rent(null, BlockStatus.DANGER);

        detector.detect(USER_ID);

        verify(notificationService).notify(user, NotificationType.FIXED_SHORTAGE, "월세 납부까지 2일, 42,000원이 모자라요",
                REASON, rent.getId());
    }

    @Test
    @DisplayName("주의(나눌 돈으로 채울 수 있음)면 보내지 않는다")
    void skipsWhenCoverable() {
        rent(null, BlockStatus.CAUTION);

        detector.detect(USER_ID);

        verify(notificationService, never()).notify(any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("이번 납부일에 이미 보냈으면 다시 보내지 않는다")
    void sendsOncePerPayDate() {
        rent(null, BlockStatus.DANGER);
        when(notificationRepository.existsByUser_IdAndTypeAndRefIdAndCreatedAtGreaterThanEqual(
                eq(USER_ID), eq(NotificationType.FIXED_SHORTAGE), eq(5L), any())).thenReturn(true);

        detector.detect(USER_ID);

        verify(notificationService, never()).notify(any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("블록에서 납부 부족 알림을 껐으면 보내지 않는다")
    void respectsBlockAlert() {
        rent(new BlockRule.Alerts(false, null, null), BlockStatus.DANGER);

        detector.detect(USER_ID);

        verify(notificationService, never()).notify(any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("납부일 당일이면 '오늘 납부일'로 말한다")
    void titleOnPayDay() {
        assertThat(FixedShortageDetector.title("월세", 0, 42_000)).isEqualTo("오늘 월세 납부일인데 42,000원이 모자라요");
    }
}

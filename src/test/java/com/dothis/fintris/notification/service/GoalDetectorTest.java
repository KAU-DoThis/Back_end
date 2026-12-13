package com.dothis.fintris.notification.service;

import com.dothis.fintris.block.entity.Block;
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
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class GoalDetectorTest {

    private static final Long USER_ID = 1L;
    private static final LocalDate DAY_20 = LocalDate.of(2026, 12, 20);
    private static final String REASON = "이번 달 100,000원 모았어요. 이대로면 월 목표 300,000원의 50%만 모여요.";

    @Mock BlockRepository blockRepository;
    @Mock BlockStatusService blockStatusService;
    @Mock NotificationRepository notificationRepository;
    @Mock NotificationSettingRepository notificationSettingRepository;
    @Mock NotificationService notificationService;
    @InjectMocks GoalDetector detector;

    private final User user = user();

    private static User user() {
        User user = User.builder().email("user@example.com").authProvider(AuthProvider.EMAIL).build();
        ReflectionTestUtils.setField(user, "id", USER_ID);
        return user;
    }

    private Block givenTrip(long balance, LocalDate dueDate) {
        Block trip = Block.builder().id(7L).user(user).type(BlockType.GOAL).name("여행").balance(balance)
                .targetAmount(1_000_000L).dueDate(dueDate).build();
        when(blockRepository.findAllByUser_IdAndTypeAndDeletedAtIsNullOrderByDisplayOrderAsc(USER_ID, BlockType.GOAL))
                .thenReturn(List.of(trip));
        return trip;
    }

    @Test
    @DisplayName("20일부터 위험이면 확보 미달 알림을 남긴다")
    void behindFrom20th() {
        Block trip = givenTrip(400_000L, LocalDate.of(2027, 6, 30));
        when(blockStatusService.judge(trip)).thenReturn(new BlockStatusJudge.Judgement(BlockStatus.DANGER, "이번 달 확보 부족", REASON));

        detector.detect(USER_ID, DAY_20);

        verify(notificationService).notify(user, NotificationType.GOAL_BEHIND, "여행, 이번 달 모으기가 늦어지고 있어요",
                REASON, 7L);
    }

    @Test
    @DisplayName("19일까지는 확보 미달을 보지 않는다")
    void notBefore20th() {
        givenTrip(400_000L, LocalDate.of(2027, 6, 30));

        detector.detect(USER_ID, DAY_20.minusDays(1));

        verify(notificationService, never()).notify(any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("이번 달에 이미 보냈으면 다시 보내지 않는다")
    void behindOncePerMonth() {
        Block trip = givenTrip(400_000L, LocalDate.of(2027, 6, 30));
        when(blockStatusService.judge(trip)).thenReturn(new BlockStatusJudge.Judgement(BlockStatus.DANGER, "이번 달 확보 부족", REASON));
        when(notificationRepository.existsByUser_IdAndTypeAndRefIdAndCreatedAtGreaterThanEqual(
                USER_ID, NotificationType.GOAL_BEHIND, 7L, DAY_20.withDayOfMonth(1).atStartOfDay())).thenReturn(true);

        detector.detect(USER_ID, DAY_20);

        verify(notificationService, never()).notify(any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("목표일이 지났는데 다 못 모았으면 기한 지남 알림을 한 번 남긴다")
    void expired() {
        givenTrip(400_000L, LocalDate.of(2026, 12, 10));

        detector.detect(USER_ID, LocalDate.of(2026, 12, 13));

        verify(notificationService).notify(eq(user), eq(NotificationType.GOAL_EXPIRED), eq("여행 목표일이 지났어요"),
                eq("1,000,000원 중 400,000원 모았어요. 기한을 늘리거나 모은 만큼으로 끝낼 수 있어요."), eq(7L));
    }

    @Test
    @DisplayName("다 모았으면 아무것도 보내지 않는다")
    void achievedSkips() {
        givenTrip(1_000_000L, LocalDate.of(2026, 12, 10));

        detector.detect(USER_ID, DAY_20);

        verify(notificationService, never()).notify(any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("목표 금액을 채우면 달성 알림을 블록마다 한 번 남긴다")
    void achieved() {
        Block trip = Block.builder().id(7L).user(user).type(BlockType.GOAL).name("여행").balance(1_000_000L)
                .targetAmount(1_000_000L).build();

        detector.checkAchieved(trip);

        verify(notificationService).notify(user, NotificationType.GOAL_ACHIEVED, "여행 목표 1,000,000원을 다 모았어요",
                "목표형 블록에서 쓰거나, 새 목표를 정할 수 있어요", 7L);
    }

    @Test
    @DisplayName("아직 못 채웠거나 이미 보냈으면 달성 알림을 남기지 않는다")
    void achievedOnce() {
        Block notYet = Block.builder().id(7L).user(user).type(BlockType.GOAL).name("여행").balance(999_999L)
                .targetAmount(1_000_000L).build();
        Block done = Block.builder().id(8L).user(user).type(BlockType.GOAL).name("노트북").balance(500_000L)
                .targetAmount(500_000L).build();
        when(notificationRepository.existsByUser_IdAndTypeAndRefIdAndCreatedAtGreaterThanEqual(
                eq(USER_ID), eq(NotificationType.GOAL_ACHIEVED), eq(8L), any())).thenReturn(true);

        detector.checkAchieved(notYet);
        detector.checkAchieved(done);

        verify(notificationService, never()).notify(any(), any(), any(), any(), any());
    }
}

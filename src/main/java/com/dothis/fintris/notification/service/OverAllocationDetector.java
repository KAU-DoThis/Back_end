package com.dothis.fintris.notification.service;

import com.dothis.fintris.account.entity.LinkedAccount;
import com.dothis.fintris.account.entity.LinkedAccountType;
import com.dothis.fintris.account.repository.LinkedAccountRepository;
import com.dothis.fintris.block.repository.BlockRepository;
import com.dothis.fintris.notification.entity.NotificationType;
import com.dothis.fintris.notification.repository.NotificationRepository;
import com.dothis.fintris.user.entity.User;
import com.dothis.fintris.waitingfund.repository.WaitingFundRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Objects;

// 배분 초과 감지 (F-09·F-21). 동기화가 끝날 때마다 돌린다
// 블록 잔액 합 + 나눌 돈 합이 실제 잔액(활성 은행 계좌 합)보다 크면 알림함에 남긴다. 홈 overAllocated와 같은 기준
// 넘친 상태가 이어지는 동안은 7일에 한 번만 보낸다. 자동으로 줄이지 않는다
@Component
@RequiredArgsConstructor
public class OverAllocationDetector {

    static final int RESEND_DAYS = 7;
    private static final ZoneId KST = ZoneId.of("Asia/Seoul");

    private final LinkedAccountRepository linkedAccountRepository;
    private final BlockRepository blockRepository;
    private final WaitingFundRepository waitingFundRepository;
    private final NotificationRepository notificationRepository;
    private final NotificationService notificationService;

    @Transactional
    public void detect(Long userId) {
        List<LinkedAccount> banks = linkedAccountRepository.findAllByUser_IdAndDeletedAtIsNullOrderByCreatedAtAsc(userId)
                .stream()
                .filter(account -> account.getType() == LinkedAccountType.BANK && account.isActive())
                .toList();
        if (banks.isEmpty()) {
            return;
        }
        long totalBalance = banks.stream().map(LinkedAccount::getBalance).filter(Objects::nonNull)
                .mapToLong(Long::longValue).sum();
        long over = blockRepository.sumBalanceByUserId(userId) + waitingFundRepository.sumAmountByUserId(userId)
                - totalBalance;
        if (over <= 0 || notificationRepository.existsByUser_IdAndTypeAndCreatedAtGreaterThanEqual(
                userId, NotificationType.OVER_ALLOCATED, LocalDateTime.now(KST).minusDays(RESEND_DAYS))) {
            return;
        }
        User user = banks.getFirst().getUser();
        notificationService.notify(user, NotificationType.OVER_ALLOCATED,
                "블록에 나눈 돈이 실제 잔액보다 %,d원 많아요".formatted(over),
                "블록이나 나눌 돈에서 그만큼 덜어 내면 실제 잔액과 맞아요", null);
    }
}

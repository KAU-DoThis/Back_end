package com.dothis.fintris.block.service;

import com.dothis.fintris.block.dto.BlockResetResponse;
import com.dothis.fintris.notification.entity.NotificationType;
import com.dothis.fintris.user.repository.UserSettingRepository;
import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Arrays;
import java.util.List;

// 블록 구성 초기화 (마이페이지, QA 45): 블록 구성(온보딩 04) 전으로 되돌려 블록을 처음부터 다시 짠다
// 블록·이동 기록·나눌 돈·더치페이 묶음·블록 확정 여부를 지운다. 연동 계좌(잔액)·거래·동의·튜토리얼·절약 목표는 그대로 둔다
// 블록에 있던 돈은 따로 옮기지 않는다: 다시 확정할 때 실제 잔액 전체를 새 블록과 '남은 돈'으로 나누기 때문이다
// 블록을 가리키는 행(거래의 블록 반영, 이동 기록, 카테고리 연결, 초불이 제안, 더치페이, 절약 목표 연결, 상품 조회 기록,
// 블록·나눌 돈 알림)을 먼저 정리하고 블록을 지운다
@Service
@RequiredArgsConstructor
public class BlockResetService {

    private static final String USER_BLOCKS = "select b.id from Block b where b.user.id = :userId";
    private static final String USER_FUNDS = "select w.id from WaitingFund w where w.user.id = :userId";

    private final EntityManager entityManager;
    private final UserSettingRepository userSettingRepository;

    @Transactional
    public BlockResetResponse reset(Long userId) {
        // 거래는 남기고 어느 블록·나눌 돈에서 얼마를 뺐는지만 지운다 (블록을 다시 확정하면 그 뒤 거래만 다시 반영된다)
        int released = entityManager.createQuery(
                        "update Transaction t set t.block = null, t.blockAmount = null, t.fundAmount = null "
                                + "where t.user.id = :userId and t.block is not null")
                .setParameter("userId", userId).executeUpdate();
        int transfers = entityManager.createQuery(
                        "delete from BlockTransfer t where t.fromBlock.id in (" + USER_BLOCKS + ") "
                                + "or t.toBlock.id in (" + USER_BLOCKS + ") "
                                + "or t.fromWaitingFund.id in (" + USER_FUNDS + ") "
                                + "or t.toWaitingFund.id in (" + USER_FUNDS + ")")
                .setParameter("userId", userId).executeUpdate();
        entityManager.createQuery("delete from CoachProposal p where p.user.id = :userId")
                .setParameter("userId", userId).executeUpdate();
        // 더치페이는 연결만 끊으면 다시 계산할 때 예전 받은 돈이 새 나눌 돈으로 들어가 잔액 합이 맞지 않는다. 묶음째 지운다 (거래는 남는다)
        entityManager.createQuery("delete from DutchPayTransaction t where t.dutchPay.id in "
                                + "(select d.id from DutchPay d where d.user.id = :userId)")
                .setParameter("userId", userId).executeUpdate();
        entityManager.createQuery("delete from DutchPay d where d.user.id = :userId")
                .setParameter("userId", userId).executeUpdate();
        entityManager.createQuery(
                        "update SavingGoal g set g.linkedBlock = null where g.linkedBlock.id in (" + USER_BLOCKS + ")")
                .setParameter("userId", userId).executeUpdate();
        entityManager.createQuery("delete from ProductViewEvent e where e.block.id in (" + USER_BLOCKS + ")")
                .setParameter("userId", userId).executeUpdate();
        entityManager.createQuery("delete from BlockCategory c where c.user.id = :userId")
                .setParameter("userId", userId).executeUpdate();
        // 지운 블록·나눌 돈을 여는 알림은 눌러도 열 곳이 없으므로 같이 지운다
        entityManager.createQuery("delete from Notification n where n.user.id = :userId and n.type in :types")
                .setParameter("userId", userId).setParameter("types", blockNotificationTypes()).executeUpdate();
        int waitingFunds = entityManager.createQuery("delete from WaitingFund w where w.user.id = :userId")
                .setParameter("userId", userId).executeUpdate();
        int blocks = entityManager.createQuery("delete from Block b where b.user.id = :userId")
                .setParameter("userId", userId).executeUpdate();

        userSettingRepository.findByUser_Id(userId).ifPresent(setting -> setting.resetBlocksConfirmation());
        return new BlockResetResponse(blocks, transfers, waitingFunds, released);
    }

    static List<NotificationType> blockNotificationTypes() {
        return Arrays.stream(NotificationType.values())
                .filter(type -> type.getRefTarget() == NotificationType.RefTarget.BLOCK
                        || type.getRefTarget() == NotificationType.RefTarget.WAITING_FUND)
                .toList();
    }
}

package com.dothis.fintris.block.service;

import com.dothis.fintris.block.dto.BlockProposalConfirmRequest;
import com.dothis.fintris.block.dto.BlockProposalConfirmResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

// 마이 '블록 구성 다시 하기'의 [시작하기]: 초기화와 새 구성 확정을 한 트랜잭션으로 한다
// 확정이 실패하면(잔액 부족 등) 초기화도 되돌려 지금 블록이 그대로 남는다
@Service
@RequiredArgsConstructor
public class BlockRedoService {

    private final BlockResetService blockResetService;
    private final BlockProposalService blockProposalService;

    @Transactional
    public BlockProposalConfirmResponse redo(Long userId, BlockProposalConfirmRequest request) {
        blockResetService.reset(userId);
        return blockProposalService.confirm(userId, request);
    }
}

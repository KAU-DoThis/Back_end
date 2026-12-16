package com.dothis.fintris.block.service;

import com.dothis.fintris.block.dto.BlockProposalConfirmRequest;
import com.dothis.fintris.block.dto.BlockProposalConfirmResponse;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class BlockRedoServiceTest {

    private static final Long USER_ID = 1L;

    @Mock BlockResetService blockResetService;
    @Mock BlockProposalService blockProposalService;
    @InjectMocks BlockRedoService service;

    @Test
    @DisplayName("초기화한 뒤 같은 요청으로 확정하고 확정 결과를 돌려준다")
    void resetsThenConfirms() {
        BlockProposalConfirmRequest request = mock(BlockProposalConfirmRequest.class);
        BlockProposalConfirmResponse confirmed = mock(BlockProposalConfirmResponse.class);
        when(blockProposalService.confirm(USER_ID, request)).thenReturn(confirmed);

        assertThat(service.redo(USER_ID, request)).isSameAs(confirmed);

        InOrder order = inOrder(blockResetService, blockProposalService);
        order.verify(blockResetService).reset(USER_ID);
        order.verify(blockProposalService).confirm(USER_ID, request);
    }
}

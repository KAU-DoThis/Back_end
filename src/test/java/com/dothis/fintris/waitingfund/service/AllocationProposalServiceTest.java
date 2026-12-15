package com.dothis.fintris.waitingfund.service;

import com.dothis.fintris.waitingfund.client.AllocationAiClient;
import com.dothis.fintris.waitingfund.client.AllocationAiRequest;
import com.dothis.fintris.waitingfund.dto.AllocationProposalResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AllocationProposalServiceTest {

    private static final Long USER_ID = 1L;
    private static final Long FUND_ID = 12L;

    @Mock AllocationDraftService allocationDraftService;
    @Mock AllocationAiClient allocationAiClient;
    @InjectMocks AllocationProposalService service;

    private final AllocationAiRequest request = new AllocationAiRequest(USER_ID, "req-1",
            new AllocationAiRequest.Fund(FUND_ID, 100_000, "추가 입금"), List.of());

    @BeforeEach
    void input() {
        Map<Long, Long> fallback = new LinkedHashMap<>();
        fallback.put(4L, 50_000L);
        when(allocationDraftService.proposalInput(eq(USER_ID), eq(FUND_ID), anyString()))
                .thenReturn(new AllocationDraftService.ProposalInput(100_000, request, Set.of(1L, 3L, 4L), fallback));
    }

    private void aiGives(List<AllocationAiClient.Item> items, String text) {
        when(allocationAiClient.propose(any()))
                .thenReturn(Optional.of(new AllocationAiClient.Result(FUND_ID, items, text)));
    }

    @Test
    void AI_제안을_검증해서_그대로_준다() {
        aiGives(List.of(new AllocationAiClient.Item(4L, 70_000L), new AllocationAiClient.Item(3L, 30_000L)),
                " 목표 기한을 고려해 저축하는 걸 추천해요. ");

        AllocationProposalResponse response = service.propose(USER_ID, FUND_ID);

        assertThat(response).isEqualTo(new AllocationProposalResponse(FUND_ID,
                List.of(new AllocationProposalResponse.Item(4L, 70_000), new AllocationProposalResponse.Item(3L, 30_000)),
                "목표 기한을 고려해 저축하는 걸 추천해요.", true));
    }

    @Test
    void AI가_실패하면_배분_화면_추천값으로_대신한다() {
        when(allocationAiClient.propose(any())).thenReturn(Optional.empty());

        AllocationProposalResponse response = service.propose(USER_ID, FUND_ID);

        assertThat(response).isEqualTo(new AllocationProposalResponse(FUND_ID,
                List.of(new AllocationProposalResponse.Item(4L, 50_000)), AllocationProposalService.FALLBACK_TEXT, false));
    }

    @Test
    void 넣을_수_없는_블록에_넣으면_쓰지_않는다() {
        aiGives(List.of(new AllocationAiClient.Item(2L, 10_000L)), "이유");

        assertThat(service.propose(USER_ID, FUND_ID).byAi()).isFalse();
    }

    @Test
    void 합계가_나눌_돈보다_크면_쓰지_않는다() {
        aiGives(List.of(new AllocationAiClient.Item(4L, 60_000L), new AllocationAiClient.Item(3L, 50_000L)), "이유");

        assertThat(service.propose(USER_ID, FUND_ID).byAi()).isFalse();
    }

    @Test
    void 같은_블록이_두_번_나오면_쓰지_않는다() {
        aiGives(List.of(new AllocationAiClient.Item(4L, 10_000L), new AllocationAiClient.Item(4L, 10_000L)), "이유");
        assertThat(service.propose(USER_ID, FUND_ID).byAi()).isFalse();
    }

    @Test
    void 금액이_0이면_쓰지_않는다() {
        aiGives(List.of(new AllocationAiClient.Item(4L, 0L)), "이유");

        assertThat(service.propose(USER_ID, FUND_ID).byAi()).isFalse();
    }

    @Test
    void 이유가_비었으면_고정_문장을_붙인다() {
        aiGives(List.of(new AllocationAiClient.Item(4L, 10_000L)), " ");

        AllocationProposalResponse response = service.propose(USER_ID, FUND_ID);

        assertThat(response.byAi()).isTrue();
        assertThat(response.text()).isEqualTo(AllocationProposalService.FALLBACK_TEXT);
    }
}

package com.dothis.fintris.goal.controller;

import com.dothis.fintris.goal.dto.GoalAction;
import com.dothis.fintris.goal.dto.GoalResolutionRequest;
import com.dothis.fintris.goal.dto.GoalResolutionResponse;
import com.dothis.fintris.goal.service.GoalService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(MockitoExtension.class)
class GoalControllerTest {

    @Mock GoalService goalService;
    @InjectMocks GoalController controller;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.standaloneSetup(controller).build();
    }

    @ParameterizedTest
    @ValueSource(strings = {"/goals/4/resolution", "/blocks/4/goal-outcome"})
    @DisplayName("목표 처리는 명세 경로와 앱 경로(/blocks/{blockId}/goal-outcome) 둘 다 같은 처리로 간다")
    void bothPaths(String path) throws Exception {
        when(goalService.resolve(any(), eq(4L), any())).thenReturn(new GoalResolutionResponse(null, List.of()));

        mockMvc.perform(post(path)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"action\":\"KEEP\",\"version\":3}"))
                .andExpect(status().isOk());

        verify(goalService).resolve(any(), eq(4L),
                eq(new GoalResolutionRequest(GoalAction.KEEP, null, null, null, 3L)));
    }
}

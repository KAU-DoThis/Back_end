package com.dothis.fintris.user.service;

import com.dothis.fintris.account.service.LinkedAccountService;
import com.dothis.fintris.user.repository.ConsentRepository;
import com.dothis.fintris.user.repository.UserRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class WithdrawnUserPurgeTest {

    @Mock UserRepository userRepository;
    @Mock ConsentRepository consentRepository;
    @Mock JdbcTemplate jdbcTemplate;
    @Mock WithdrawnUserPurger purgerMock;
    @Mock LinkedAccountService linkedAccountService;

    @Test
    @DisplayName("users는 마지막에, 탈퇴한 사용자만 지운다")
    void usersLast() {
        List<String> statements = WithdrawnUserPurger.DELETE_STATEMENTS;

        assertThat(statements.getLast()).startsWith("DELETE FROM users").contains("deleted_at IS NOT NULL");
        assertThat(statements.getFirst()).startsWith("DELETE FROM coach_proposals");
    }

    @Test
    @DisplayName("문장의 ? 자리마다 같은 user_id를 넣는다")
    void bindsUserIdToEveryPlaceholder() {
        new WithdrawnUserPurger(jdbcTemplate).purge(7L);

        String transfers = WithdrawnUserPurger.DELETE_STATEMENTS.get(1);
        verify(jdbcTemplate).update(transfers, 7L, 7L, 7L, 7L);
        verify(jdbcTemplate).update("DELETE FROM users WHERE user_id = ? AND deleted_at IS NOT NULL", 7L);
    }

    @Test
    @DisplayName("한 사용자가 실패해도 나머지 사용자는 지운다")
    void continuesAfterFailure() {
        when(userRepository.findIdsWithdrawnBefore(any())).thenReturn(List.of(1L, 2L));
        doThrow(new RuntimeException("fk")).when(purgerMock).purge(1L);

        new WithdrawnUserPurgeScheduler(userRepository, purgerMock, linkedAccountService).purgeWithdrawnUsers();

        verify(purgerMock).purge(2L);
    }

    @Test
    @DisplayName("지우기 전에 남은 연동을 CODEF에서 해제하고, 해제가 실패해도 지운다")
    void unlinksRemainingBeforePurge() {
        when(userRepository.findIdsWithdrawnBefore(any())).thenReturn(List.of(1L));
        doThrow(new RuntimeException("db")).when(linkedAccountService).unlinkAll(1L);

        new WithdrawnUserPurgeScheduler(userRepository, purgerMock, linkedAccountService).purgeWithdrawnUsers();

        InOrder inOrder = inOrder(linkedAccountService, purgerMock);
        inOrder.verify(linkedAccountService).unlinkAll(1L);
        inOrder.verify(purgerMock).purge(1L);
    }

    @Test
    @DisplayName("CODEF 철회 사용자는 금융 데이터만 지우고 계정·동의는 남긴다")
    void financialDataOnly() {
        new WithdrawnUserPurger(jdbcTemplate).purgeFinancialData(7L);

        verify(jdbcTemplate).update("DELETE FROM transactions WHERE user_id = ?", 7L);
        verify(jdbcTemplate).update("DELETE FROM linked_accounts WHERE user_id = ?", 7L);
        verify(jdbcTemplate).update(
                "UPDATE user_settings SET blocks_confirmed = 0, blocks_confirmed_at = NULL WHERE user_id = ?", 7L);
        verify(jdbcTemplate, never()).update("DELETE FROM consents WHERE user_id = ?", 7L);
        verify(jdbcTemplate, never()).update("DELETE FROM users WHERE user_id = ? AND deleted_at IS NOT NULL", 7L);
    }

    @Test
    @DisplayName("CODEF 철회 사용자 한 명이 실패해도 나머지는 지운다")
    void codefPurgeContinuesAfterFailure() {
        when(consentRepository.findUserIdsCodefWithdrawnBefore(any())).thenReturn(List.of(1L, 2L));
        doThrow(new RuntimeException("fk")).when(purgerMock).purgeFinancialData(1L);

        new CodefWithdrawnDataPurgeScheduler(consentRepository, purgerMock, linkedAccountService).purgeCodefWithdrawnData();

        verify(purgerMock).purgeFinancialData(2L);
    }

    @Test
    @DisplayName("탈퇴·철회한 날 + 30일 새벽에 지운다 (안내한 삭제 예정일과 같은 날)")
    void deletesOnAnnouncedDay() {
        LocalDate today = LocalDate.of(2026, 12, 31);

        // 12월 1일 23시 59분에 탈퇴·철회 → 12월 31일에 지운다, 12월 2일 0시면 아직 아니다
        assertThat(WithdrawnUserPurgeScheduler.cutoff(today)).isEqualTo(LocalDateTime.of(2026, 12, 2, 0, 0));
        assertThat(CodefWithdrawnDataPurgeScheduler.cutoff(today)).isEqualTo(LocalDateTime.of(2026, 12, 2, 0, 0));
    }
}

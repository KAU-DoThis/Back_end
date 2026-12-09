package com.dothis.fintris.user.service;

import com.dothis.fintris.user.repository.UserRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class WithdrawnUserPurgeTest {

    @Mock UserRepository userRepository;
    @Mock JdbcTemplate jdbcTemplate;
    @Mock WithdrawnUserPurger purgerMock;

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

        new WithdrawnUserPurgeScheduler(userRepository, purgerMock).purgeWithdrawnUsers();

        verify(purgerMock).purge(2L);
    }
}

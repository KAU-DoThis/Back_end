package com.dothis.fintris.auth.service;

import com.dothis.fintris.auth.service.EmailVerificationCodeStore.Result;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

class EmailVerificationCodeStoreTest {

    private final EmailVerificationCodeStore store = new EmailVerificationCodeStore();
    private final LocalDateTime now = LocalDateTime.of(2026, 12, 16, 10, 0);

    @Test
    void 맞는_번호는_한_번만_통과한다() {
        String code = store.issue(1L, now);

        assertThat(code).matches("\\d{6}");
        assertThat(store.check(1L, code, now)).isEqualTo(Result.MATCHED);
        assertThat(store.check(1L, code, now)).isEqualTo(Result.EXPIRED);
    }

    @Test
    void 십분이_지나면_만료된다() {
        String code = store.issue(1L, now);

        assertThat(store.check(1L, code, now.plusMinutes(10))).isEqualTo(Result.EXPIRED);
    }

    @Test
    void 다섯_번_틀리면_맞는_번호도_쓸_수_없다() {
        String code = store.issue(1L, now);
        String wrong = code.equals("000000") ? "111111" : "000000";

        for (int i = 0; i < 4; i++) {
            assertThat(store.check(1L, wrong, now)).isEqualTo(Result.WRONG);
        }
        assertThat(store.check(1L, wrong, now)).isEqualTo(Result.EXPIRED);
        assertThat(store.check(1L, code, now)).isEqualTo(Result.EXPIRED);
    }

    @Test
    void 새_번호를_받으면_전_번호는_쓸_수_없다() {
        String first = store.issue(1L, now);
        String second = store.issue(1L, now);

        if (!first.equals(second)) {
            assertThat(store.check(1L, first, now)).isEqualTo(Result.WRONG);
        }
        assertThat(store.check(1L, second, now)).isEqualTo(Result.MATCHED);
    }
}

package com.dothis.fintris.user.service;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;

// 탈퇴한 사용자의 데이터를 모두 지운다. FK에 CASCADE가 없어서 참조하는 쪽부터 순서대로 지운다
// 사용자 데이터 테이블이 새로 생기면 여기에도 넣는다 (users를 참조하는 행이 남으면 users 삭제가 FK로 실패한다)
@Component
@RequiredArgsConstructor
public class WithdrawnUserPurger {

    private static final String USER_BLOCKS = "SELECT block_id FROM blocks WHERE user_id = ?";
    private static final String USER_FUNDS = "SELECT waiting_fund_id FROM waiting_funds WHERE user_id = ?";

    // 각 문장의 ? 자리에는 모두 같은 user_id가 들어간다
    // 금융 데이터: CODEF 동의를 철회하고 30일이 지나도 지운다
    static final List<String> FINANCIAL_DATA_STATEMENTS = List.of(
            "DELETE FROM coach_proposals WHERE user_id = ?",
            "DELETE FROM block_transfers WHERE from_block_id IN (" + USER_BLOCKS + ") OR to_block_id IN (" + USER_BLOCKS + ")"
                    + " OR from_waiting_fund_id IN (" + USER_FUNDS + ") OR to_waiting_fund_id IN (" + USER_FUNDS + ")",
            "DELETE FROM dutch_pay_transactions WHERE dutch_pay_id IN (SELECT dutch_pay_id FROM dutch_pays WHERE user_id = ?)",
            "DELETE FROM dutch_pays WHERE user_id = ?",
            "DELETE FROM receivables WHERE user_id = ?",
            "DELETE FROM context_questions WHERE user_id = ?",
            "DELETE FROM context_rules WHERE user_id = ?",
            "DELETE FROM notifications WHERE user_id = ?",
            "DELETE FROM saving_goals WHERE user_id = ?",
            "DELETE FROM saving_suggestions WHERE user_id = ?",
            "DELETE FROM transactions WHERE user_id = ?",
            "DELETE FROM product_view_events WHERE user_id = ?",
            "DELETE FROM block_categories WHERE user_id = ?",
            "DELETE FROM block_status_logs WHERE block_id IN (" + USER_BLOCKS + ")",
            "DELETE FROM blocks WHERE user_id = ?",
            "DELETE FROM waiting_funds WHERE user_id = ?",
            "DELETE FROM linked_accounts WHERE user_id = ?");

    // 계정 데이터: 탈퇴한 사용자만 지운다
    static final List<String> ACCOUNT_STATEMENTS = List.of(
            "DELETE FROM notification_logs WHERE user_id = ?",
            "DELETE FROM notification_settings WHERE user_id = ?",
            "DELETE FROM push_tokens WHERE user_id = ?",
            "DELETE FROM consents WHERE user_id = ?",
            "DELETE FROM user_settings WHERE user_id = ?",
            "DELETE FROM social_accounts WHERE user_id = ?",
            "DELETE FROM refresh_tokens WHERE user_id = ?",
            "DELETE FROM users WHERE user_id = ? AND deleted_at IS NOT NULL");

    static final List<String> DELETE_STATEMENTS =
            Stream.concat(FINANCIAL_DATA_STATEMENTS.stream(), ACCOUNT_STATEMENTS.stream()).toList();

    // 금융 데이터를 지운 뒤 다시 연동하면 블록 구성부터 다시 하도록 확정 기록도 지운다
    private static final String RESET_BLOCKS_CONFIRMED =
            "UPDATE user_settings SET blocks_confirmed = 0, blocks_confirmed_at = NULL WHERE user_id = ?";

    private final JdbcTemplate jdbcTemplate;

    // 한 사용자를 한 트랜잭션으로 지운다. 중간에 실패하면 그 사용자는 통째로 남아 다음 날 다시 지운다
    @Transactional
    public void purge(Long userId) {
        run(DELETE_STATEMENTS, userId);
    }

    // CODEF 동의 철회 30일 뒤: 계정·동의·알림 설정은 남기고 금융 데이터만 지운다
    @Transactional
    public void purgeFinancialData(Long userId) {
        run(FINANCIAL_DATA_STATEMENTS, userId);
        jdbcTemplate.update(RESET_BLOCKS_CONFIRMED, userId);
    }

    private void run(List<String> statements, Long userId) {
        for (String sql : statements) {
            int params = (int) sql.chars().filter(c -> c == '?').count();
            Object[] args = new Object[params];
            Arrays.fill(args, userId);
            jdbcTemplate.update(sql, args);
        }
    }
}

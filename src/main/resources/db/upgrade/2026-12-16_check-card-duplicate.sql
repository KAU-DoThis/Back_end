-- =====================================================================
-- 체크카드 중복 숨기기를 위한 증분 SQL (MySQL 8.x)
-- 체크카드 결제는 카드 승인과 은행 출금에 둘 다 찍힌다. 은행 쪽 출금에 표시를 남겨 거래 목록에서 뺀다.
-- schema.sql은 빈 DB용이라 이미 만들어진 DB에는 이 파일을 한 번 실행한다.
-- JPA_DDL_AUTO=validate로 띄우는 DB는 배포 전에 먼저 실행해야 앱이 시작된다.
--
-- 실행: mysql -u <user> -p <database> < 2026-12-16_check-card-duplicate.sql
-- =====================================================================

SET NAMES utf8mb4;

ALTER TABLE transactions
    ADD COLUMN check_card_duplicate TINYINT(1) NOT NULL DEFAULT 0
        COMMENT '체크카드 결제의 은행 쪽 출금. 카드 승인과 같은 결제라 소비 제외하고 거래 목록에서 뺀다'
        AFTER excluded;

-- 이미 체크카드 중복으로 소비 제외된 은행 출금에 표시를 남긴다 (같은 날·같은 금액의 카드 승인이 1분 이내, 시각이 없으면 같은 날)
UPDATE transactions b
    JOIN linked_accounts ba ON ba.linked_account_id = b.linked_account_id AND ba.type = 'BANK'
    JOIN transactions c ON c.user_id = b.user_id AND c.direction = 'OUT' AND c.is_canceled = 0
        AND c.amount = b.amount AND DATE(c.occurred_at) = DATE(b.occurred_at)
        AND (ABS(TIMESTAMPDIFF(SECOND, c.occurred_at, b.occurred_at)) <= 60 OR TIME(b.occurred_at) = '00:00:00')
    JOIN linked_accounts ca ON ca.linked_account_id = c.linked_account_id AND ca.type = 'CARD'
SET b.check_card_duplicate = 1
WHERE b.excluded = 1 AND b.direction = 'OUT' AND b.is_canceled = 0;

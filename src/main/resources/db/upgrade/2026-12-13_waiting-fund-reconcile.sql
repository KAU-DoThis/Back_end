-- =====================================================================
-- 나눌 돈 맞추기(#59)를 위한 증분 SQL (MySQL 8.x)
-- schema.sql은 빈 DB용이라 이미 만들어진 DB에는 이 파일을 한 번 실행한다.
-- JPA_DDL_AUTO=validate로 띄우는 DB는 배포 전에 먼저 실행해야 앱이 시작된다.
--
-- 실행: mysql -u <user> -p <database> < 2026-12-13_waiting-fund-reconcile.sql
-- =====================================================================

SET NAMES utf8mb4;

-- 블록이 0에서 멈춰 모자란 금액 중 나눌 돈에서 뺀 금액. 거래를 되돌릴 때 이만큼 나눌 돈(남은 돈)으로 돌려준다
ALTER TABLE transactions
    ADD COLUMN fund_amount BIGINT NULL
        COMMENT '블록이 0에서 멈춰 모자란 금액 중 나눌 돈에서 뺀 금액. 되돌릴 때 나눌 돈(남은 돈)으로 돌려준다 (#59)'
        AFTER block_amount;

-- 입금 거래로 만든 추가 입금 나눌 돈을 거래로 찾는다
CREATE INDEX idx_waiting_funds_source_transaction ON waiting_funds (source_transaction_id);

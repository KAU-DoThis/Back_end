-- =====================================================================
-- 절약 후보에서 뺀 지출 다시 포함(F-02)을 위한 증분 SQL (MySQL 8.x)
-- JPA_DDL_AUTO=validate로 띄우는 DB는 배포 전에 먼저 실행해야 앱이 시작된다.
--
-- 실행: mysql -u <user> -p <database> < 2026-12-01_saving-exclusion.sql
-- =====================================================================

SET NAMES utf8mb4;

ALTER TABLE transactions
    ADD COLUMN saving_included TINYINT(1) NOT NULL DEFAULT 0
        COMMENT '야근으로 답해 절약 후보에서 뺀 거래를 사용자가 다시 넣음 (F-02)' AFTER is_canceled;

-- =====================================================================
-- 절약 목표 지난달 기준·횟수 목표(F-03)를 위한 증분 SQL (MySQL 8.x)
-- 2026-12-01_saving-goals-columns.sql(절약 후보 PR) 다음에 실행한다.
--   그 파일이 suggestion_id·waiting_fund_id·confirmed_at·active_key·version을 추가하고,
--   이 파일은 횟수 컬럼 3개만 추가한다.
-- JPA_DDL_AUTO=validate로 띄우는 DB는 배포 전에 먼저 실행해야 앱이 시작된다.
-- ddl-auto=update로 띄운 DB는 이미 컬럼이 있으므로 실행하지 않는다.
--
-- 실행: mysql -u <user> -p <database> < 2026-12-12_saving-goals.sql
-- =====================================================================

SET NAMES utf8mb4;

ALTER TABLE saving_goals
    ADD COLUMN base_count   INT NOT NULL DEFAULT 0 COMMENT '기준 횟수 = 지난달 결제 건수' AFTER base_amount,
    ADD COLUMN target_count INT NULL COMMENT '목표 횟수. 금액으로만 정했으면 NULL' AFTER target_amount,
    ADD COLUMN actual_count INT NULL COMMENT '확정 때 실제 결제 횟수. 기록 전에 확정했으면 NULL' AFTER actual_amount;

-- =====================================================================
-- 절약 목표(F-03) 엔티티에 맞추는 증분 SQL (MySQL 8.x)
-- 2026-11-25_dutch-pay-share.sql 다음에 실행한다.
-- 동시 처리 방지(버전·진행 중 키), 확정 기록, 지난달 기준·횟수 목표 컬럼을 추가한다.
-- JPA_DDL_AUTO=validate로 띄우는 DB는 배포 전에 먼저 실행해야 앱이 시작된다.
--
-- 실행: mysql -u <user> -p <database> < 2026-12-12_saving-goals.sql
-- =====================================================================

SET NAMES utf8mb4;

ALTER TABLE saving_goals
    ADD COLUMN base_count      INT          NOT NULL DEFAULT 0 COMMENT '기준 횟수 = 지난달 결제 건수' AFTER base_amount,
    ADD COLUMN target_count    INT          NULL COMMENT '목표 횟수. 금액으로만 정했으면 NULL' AFTER target_amount,
    ADD COLUMN actual_count    INT          NULL COMMENT '확정 때 실제 결제 횟수. 기록 전에 확정했으면 NULL' AFTER actual_amount,
    ADD COLUMN suggestion_id   BIGINT       NULL COMMENT '만든 절약 후보' AFTER linked_block_id,
    ADD COLUMN waiting_fund_id BIGINT       NULL COMMENT '확정 때 만든 절약분 나눌 돈' AFTER confirmed_saving,
    ADD COLUMN confirmed_at    DATETIME(6)  NULL AFTER waiting_fund_id,
    ADD COLUMN active_key      VARCHAR(50)  NULL COMMENT '진행 중일 때만 "사용자ID:카테고리ID"' AFTER confirmed_at,
    ADD COLUMN version         BIGINT       NOT NULL DEFAULT 0 COMMENT '@Version 낙관적 잠금' AFTER active_key,
    ADD UNIQUE KEY uk_saving_goals_active_key (active_key);

-- 이미 있는 진행 중 목표에 진행 중 키를 채운다
UPDATE saving_goals SET active_key = CONCAT(user_id, ':', category_id) WHERE status = 'ACTIVE';

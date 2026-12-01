-- =====================================================================
-- 절약 목표(F-03) 엔티티에 있고 schema.sql에 빠져 있던 칸 (MySQL 8.x)
-- JPA_DDL_AUTO=validate로 띄우는 DB는 배포 전에 먼저 실행해야 앱이 시작된다.
--
-- JPA_DDL_AUTO=update로 띄운 적이 있는 DB에는 이 칸들이 이미 있다. 그때는 실행하지 않는다
-- 확인: SHOW COLUMNS FROM saving_goals LIKE 'active_key';
--
-- 실행: mysql -u <user> -p <database> < 2026-12-01_saving-goals-columns.sql
-- =====================================================================

SET NAMES utf8mb4;

ALTER TABLE saving_goals
    ADD COLUMN suggestion_id   BIGINT      NULL COMMENT '어떤 절약 후보에서 만들었는지' AFTER linked_block_id,
    ADD COLUMN waiting_fund_id BIGINT      NULL COMMENT '확정 때 만든 절약분 대기 자금. 옮길 돈이 없었으면 NULL' AFTER confirmed_saving,
    ADD COLUMN confirmed_at    DATETIME(6) NULL AFTER waiting_fund_id,
    ADD COLUMN active_key      VARCHAR(50) NULL COMMENT '진행 중일 때만 "사용자ID:카테고리ID". 같은 카테고리 진행 중 목표 중복을 막는다' AFTER confirmed_at,
    ADD COLUMN version         BIGINT      NOT NULL DEFAULT 0 COMMENT '@Version 낙관적 잠금' AFTER active_key,
    ADD UNIQUE KEY uk_saving_goals_active_key (active_key);

-- 이미 진행 중인 목표에도 중복 막기 키를 채운다
UPDATE saving_goals SET active_key = CONCAT(user_id, ':', category_id) WHERE status = 'ACTIVE';

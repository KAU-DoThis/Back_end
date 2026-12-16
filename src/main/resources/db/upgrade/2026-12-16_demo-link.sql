-- =====================================================================
-- 개발자 계좌 체험(POST /linked-accounts/demo)을 위한 증분 SQL (MySQL 8.x)
-- 체험으로 빌린 연동은 해제·탈퇴해도 CODEF 등록을 지우지 않도록 표시해 둔다.
-- schema.sql은 빈 DB용이라 이미 만들어진 DB에는 이 파일을 한 번 실행한다.
-- JPA_DDL_AUTO=validate로 띄우는 DB는 배포 전에 먼저 실행해야 앱이 시작된다.
--
-- 실행: mysql -u <user> -p <database> < 2026-12-16_demo-link.sql
-- =====================================================================

SET NAMES utf8mb4;

ALTER TABLE linked_accounts
    ADD COLUMN is_demo TINYINT(1) NOT NULL DEFAULT 0
        COMMENT '개발자 계좌 체험으로 빌린 연동. 해제해도 CODEF 등록을 지우지 않는다'
        AFTER is_active;

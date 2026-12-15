-- =====================================================================
-- 우리은행 자동 동기화를 위한 증분 SQL (MySQL 8.x)
-- 우리은행은 거래내역을 조회할 때마다 출금계좌번호·비밀번호를 요구해 연동한 계좌에 암호화해 둔다.
-- schema.sql은 빈 DB용이라 이미 만들어진 DB에는 이 파일을 한 번 실행한다.
-- JPA_DDL_AUTO=validate로 띄우는 DB는 배포 전에 먼저 실행해야 앱이 시작된다.
--
-- 실행: mysql -u <user> -p <database> < 2026-12-16_withdraw-account.sql
-- =====================================================================

SET NAMES utf8mb4;

ALTER TABLE linked_accounts
    ADD COLUMN withdraw_account_no VARCHAR(512) NULL
        COMMENT '출금계좌번호, 암호화 저장. 조회마다 요구하는 기관(우리은행)만'
        AFTER account_number_last4,
    ADD COLUMN withdraw_account_password VARCHAR(1024) NULL
        COMMENT 'CODEF 공개키로 암호화된 출금계좌 비밀번호를 한 번 더 암호화 저장. 우리은행만'
        AFTER withdraw_account_no;

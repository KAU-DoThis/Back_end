-- =====================================================================
-- 절약 후보(F-02)를 위한 증분 SQL (MySQL 8.x)
-- schema.sql은 빈 DB용이라 이미 만들어진 DB에는 이 파일을 한 번 실행한다.
-- JPA_DDL_AUTO=validate로 띄우는 DB는 배포 전에 먼저 실행해야 앱이 시작된다.
--
-- 실행: mysql -u <user> -p <database> < 2026-12-01_saving-suggestions.sql
-- =====================================================================

SET NAMES utf8mb4;

-- 후보는 조회 때마다 계산하고, ID와 관심 없음·목표 설정 상태만 남긴다
CREATE TABLE saving_suggestions (
    saving_suggestion_id   BIGINT       NOT NULL AUTO_INCREMENT,
    user_id                BIGINT       NOT NULL,
    category_id            BIGINT       NOT NULL,
    base_month             CHAR(7)      NOT NULL COMMENT '후보를 뽑은 달 (yyyy-MM). 달마다 새 후보',
    reason                 VARCHAR(20)  NOT NULL COMMENT 'INCREASED / REPEATED / DUPLICATE',
    action_text            VARCHAR(255) NOT NULL,
    base_amount            BIGINT       NOT NULL COMMENT '이번 달 쓴 돈',
    expected_saving_amount BIGINT       NOT NULL,
    status                 VARCHAR(20)  NOT NULL DEFAULT 'PENDING' COMMENT 'PENDING / GOAL_SET / DISMISSED',
    created_at             DATETIME(6)  NOT NULL,
    updated_at             DATETIME(6)  NOT NULL,
    PRIMARY KEY (saving_suggestion_id),
    UNIQUE KEY uk_saving_suggestions_month (user_id, category_id, base_month),
    CONSTRAINT fk_saving_suggestions_user     FOREIGN KEY (user_id)     REFERENCES users (user_id),
    CONSTRAINT fk_saving_suggestions_category FOREIGN KEY (category_id) REFERENCES categories (category_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

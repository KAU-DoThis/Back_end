-- =====================================================================
-- 금융상품 비교(F-24)를 위한 증분 SQL (MySQL 8.x)
-- schema.sql은 빈 DB용이라 이미 만들어진 DB에는 이 파일을 한 번 실행한다.
-- JPA_DDL_AUTO=validate로 띄우는 DB는 배포 전에 먼저 실행해야 앱이 시작된다.
--
-- 실행: mysql -u <user> -p <database> < 2026-12-12_products.sql
-- =====================================================================

SET NAMES utf8mb4;

-- 금융상품 (F-24). 금융감독원 '금융상품 한눈에' 공시를 매달 받아 상품·저축 기간·금리 유형별로 한 행씩 저장한다
CREATE TABLE products (
    product_id          BIGINT        NOT NULL AUTO_INCREMENT,
    type                VARCHAR(20)   NOT NULL COMMENT 'SAVINGS(적금)',
    sector              VARCHAR(20)   NOT NULL COMMENT 'BANK(은행) / SAVINGS_BANK(저축은행)',
    fin_co_no           VARCHAR(20)   NOT NULL COMMENT '금융회사 코드',
    fin_prdt_cd         VARCHAR(50)   NOT NULL COMMENT '금융상품 코드',
    institution         VARCHAR(100)  NOT NULL COMMENT '금융회사 이름',
    name                VARCHAR(200)  NOT NULL,
    term_months         INT           NOT NULL COMMENT '저축 기간(개월)',
    rate_type           VARCHAR(10)   NOT NULL COMMENT 'SIMPLE(단리) / COMPOUND(복리)',
    reserve_type        VARCHAR(10)   NOT NULL COMMENT 'FIXED(정액적립식) / FREE(자유적립식)',
    base_rate           DECIMAL(5,2)  NOT NULL COMMENT '기본 금리(연 %, 세전)',
    max_rate            DECIMAL(5,2)  NULL COMMENT '우대 조건을 모두 채웠을 때 최고 금리(연 %, 세전)',
    conditions          TEXT          NULL COMMENT '우대 조건 원문',
    join_way            VARCHAR(255)  NULL,
    join_member         VARCHAR(255)  NULL COMMENT '가입 대상 원문',
    join_restricted     TINYINT(1)    NOT NULL COMMENT '공시의 가입 제한(서민전용·일부제한)이 있는지',
    max_limit           BIGINT        NULL COMMENT '최고 한도(원). 없으면 NULL',
    base_date           DATE          NOT NULL COMMENT '금리 기준일(공시 시작일)',
    created_at          DATETIME(6)   NOT NULL,
    updated_at          DATETIME(6)   NOT NULL,
    PRIMARY KEY (product_id),
    UNIQUE KEY uk_products_option (type, fin_co_no, fin_prdt_cd, term_months, rate_type, reserve_type),
    KEY idx_products_type_term (type, term_months)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 상품 비교 조회 기록 (F-24, KPI). 상품은 매달 다시 받으며 지워질 수 있어 product_id에 FK를 걸지 않는다
CREATE TABLE product_view_events (
    product_view_event_id BIGINT      NOT NULL AUTO_INCREMENT,
    user_id               BIGINT      NOT NULL,
    block_id              BIGINT      NOT NULL,
    product_id            BIGINT      NOT NULL,
    viewed_at             DATETIME(6) NOT NULL,
    PRIMARY KEY (product_view_event_id),
    KEY idx_product_view_events_user (user_id),
    CONSTRAINT fk_product_view_events_user  FOREIGN KEY (user_id)  REFERENCES users (user_id),
    CONSTRAINT fk_product_view_events_block FOREIGN KEY (block_id) REFERENCES blocks (block_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

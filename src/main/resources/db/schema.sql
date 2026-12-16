-- =====================================================================
-- FINTRIS P0 스키마 (MySQL 8.x)
-- 기준: FINTRIS_개발_컨텍스트_v3.md 8장 (기능 명세서 F-01~F-26)
-- 작성: 2026-10-13
-- 수정: 2026-11-04 (v5) BE↔AI 거래 분류 연동 명세 반영 — [v5] 표시
--   transactions: merchant_type 추가, external_key 규칙·유니크 범위(user_id), 미분류 조회 인덱스
--   context_questions: user_id·options·status·sent_at 추가, type EASY_PAY→UNKNOWN_ITEM, 거래당 1개
--   context_rules: question_type·category_id 추가, tag NULL 허용
--
-- 빈 DB용이다. 이미 만들어진 DB는 db/upgrade/ 아래 증분 SQL을 순서대로 실행한다
--
-- 규칙
--  - PK: BIGINT AUTO_INCREMENT, 이름은 {단수}_id
--  - 테이블 복수형 snake_case, enum은 VARCHAR (JPA @Enumerated STRING)
--  - 공통 컬럼 created_at, updated_at (이력·로그 테이블은 created_at만)
--  - 금액은 BIGINT(원 단위), FK는 걸되 CASCADE 없음
--
-- TBD
--  - linked_accounts를 connections / linked_accounts로 나눌지 → 지금은 한 테이블
--  - user_settings.nickname 필요 여부 → NULL 허용으로 둠
-- =====================================================================

SET NAMES utf8mb4;

-- ---------------------------------------------------------------------
-- 1. 계정 (F-17, F-18)
-- ---------------------------------------------------------------------

CREATE TABLE users (
    user_id             BIGINT       NOT NULL AUTO_INCREMENT,
    email               VARCHAR(255) NOT NULL,
    password            VARCHAR(255) NULL COMMENT '소셜 가입은 NULL',
    auth_provider       VARCHAR(20)  NOT NULL COMMENT 'EMAIL / GOOGLE / KAKAO',
    email_verified      TINYINT(1)   NOT NULL DEFAULT 0,
    plan                VARCHAR(20)  NOT NULL DEFAULT 'FREE' COMMENT 'FREE / PREMIUM',
    last_login_at       DATETIME(6)  NULL,
    failed_login_count  INT          NOT NULL DEFAULT 0 COMMENT '5회 연속 실패 시 잠금',
    locked_until        DATETIME(6)  NULL COMMENT '10분 로그인 제한',
    deleted_at          DATETIME(6)  NULL,
    created_at          DATETIME(6)  NOT NULL,
    updated_at          DATETIME(6)  NOT NULL,
    PRIMARY KEY (user_id),
    UNIQUE KEY uk_users_email (email)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE social_accounts (
    social_account_id   BIGINT       NOT NULL AUTO_INCREMENT,
    user_id             BIGINT       NOT NULL,
    provider            VARCHAR(20)  NOT NULL COMMENT 'GOOGLE / KAKAO',
    provider_user_id    VARCHAR(255) NOT NULL COMMENT '구글 sub, 카카오 id',
    created_at          DATETIME(6)  NOT NULL,
    updated_at          DATETIME(6)  NOT NULL,
    PRIMARY KEY (social_account_id),
    UNIQUE KEY uk_social_provider_user (provider, provider_user_id),
    CONSTRAINT fk_social_accounts_user FOREIGN KEY (user_id) REFERENCES users (user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE refresh_tokens (
    refresh_token_id    BIGINT       NOT NULL AUTO_INCREMENT,
    user_id             BIGINT       NOT NULL,
    token               VARCHAR(512) NOT NULL,
    expires_at          DATETIME(6)  NOT NULL,
    created_at          DATETIME(6)  NOT NULL,
    updated_at          DATETIME(6)  NOT NULL,
    PRIMARY KEY (refresh_token_id),
    UNIQUE KEY uk_refresh_tokens_token (token),
    CONSTRAINT fk_refresh_tokens_user FOREIGN KEY (user_id) REFERENCES users (user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 동의는 바뀔 때마다 행을 추가한다(이력). 최신 상태 = item별 가장 최근 행
CREATE TABLE consents (
    consent_id          BIGINT       NOT NULL AUTO_INCREMENT,
    user_id             BIGINT       NOT NULL,
    item                VARCHAR(40)  NOT NULL COMMENT 'TERMS / PRIVACY / CODEF / AGE_14 / MARKETING',
    agreed              TINYINT(1)   NOT NULL,
    doc_version         VARCHAR(20)  NOT NULL,
    created_at          DATETIME(6)  NOT NULL COMMENT '= changed_at',
    PRIMARY KEY (consent_id),
    KEY idx_consents_user_item (user_id, item, created_at),
    CONSTRAINT fk_consents_user FOREIGN KEY (user_id) REFERENCES users (user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE user_settings (
    user_setting_id     BIGINT       NOT NULL AUTO_INCREMENT,
    user_id             BIGINT       NOT NULL,
    tutorial_done       TINYINT(1)   NOT NULL DEFAULT 0,
    blocks_confirmed    TINYINT(1)   NOT NULL DEFAULT 0 COMMENT '초기 블록 확정 여부. 온보딩 단계는 저장하지 않고 계산한다',
    blocks_confirmed_at DATETIME(6)  NULL COMMENT '처음 초기 블록을 확정한 시각. 이후에 일어난 거래만 블록에 반영한다 (F-21)',
    nickname            VARCHAR(30)  NULL COMMENT 'TBD: 필요 여부',
    created_at          DATETIME(6)  NOT NULL,
    updated_at          DATETIME(6)  NOT NULL,
    PRIMARY KEY (user_setting_id),
    UNIQUE KEY uk_user_settings_user (user_id),
    CONSTRAINT fk_user_settings_user FOREIGN KEY (user_id) REFERENCES users (user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- ---------------------------------------------------------------------
-- 2. 계좌·카드 연동 (F-19)
-- ---------------------------------------------------------------------

CREATE TABLE linked_accounts (
    linked_account_id     BIGINT       NOT NULL AUTO_INCREMENT,
    user_id               BIGINT       NOT NULL,
    institution_code      VARCHAR(10)  NOT NULL,
    type                  VARCHAR(10)  NOT NULL COMMENT 'BANK / CARD',
    connected_id          VARCHAR(512) NOT NULL COMMENT 'CODEF connectedId, 암호화 저장',
    account_name          VARCHAR(100) NULL,
    account_number        VARCHAR(512) NULL COMMENT '전체 계좌번호, 암호화 저장. 카드는 마스킹된 카드번호',
    account_number_last4  CHAR(4)      NULL COMMENT '화면 표시용 뒤 4자리',
    withdraw_account_no   VARCHAR(512)  NULL COMMENT '출금계좌번호, 암호화 저장. 조회마다 요구하는 기관(우리은행)만',
    withdraw_account_password VARCHAR(1024) NULL COMMENT 'CODEF 공개키로 암호화된 출금계좌 비밀번호를 한 번 더 암호화 저장. 우리은행만',
    balance               BIGINT       NULL COMMENT '카드는 NULL',
    balance_updated_at    DATETIME(6)  NULL,
    is_active             TINYINT(1)   NOT NULL DEFAULT 1 COMMENT '미배분 잔액 계산 포함 여부',
    is_demo               TINYINT(1)   NOT NULL DEFAULT 0 COMMENT '개발자 계좌 체험으로 빌린 연동. 해제해도 CODEF 등록을 지우지 않는다',
    status                VARCHAR(20)  NOT NULL DEFAULT 'ACTIVE' COMMENT 'ACTIVE / EXPIRED / ERROR',
    last_synced_at        DATETIME(6)  NULL,
    deleted_at            DATETIME(6)  NULL,
    created_at            DATETIME(6)  NOT NULL,
    updated_at            DATETIME(6)  NOT NULL,
    PRIMARY KEY (linked_account_id),
    KEY idx_linked_accounts_user_active (user_id, is_active),
    CONSTRAINT fk_linked_accounts_user FOREIGN KEY (user_id) REFERENCES users (user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- ---------------------------------------------------------------------
-- 3. 카테고리 (F-20) — 시드 데이터는 파일 맨 아래
-- ---------------------------------------------------------------------

CREATE TABLE categories (
    category_id         BIGINT       NOT NULL AUTO_INCREMENT,
    code                VARCHAR(30)  NOT NULL,
    name                VARCHAR(30)  NOT NULL,
    category_type       VARCHAR(10)  NOT NULL COMMENT 'EXPENSE / TRANSFER',
    display_order       INT          NOT NULL,
    created_at          DATETIME(6)  NOT NULL,
    updated_at          DATETIME(6)  NOT NULL,
    PRIMARY KEY (category_id),
    UNIQUE KEY uk_categories_code (code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- ---------------------------------------------------------------------
-- 4. 블록 (F-04, F-06, F-07, F-11)
-- ---------------------------------------------------------------------

CREATE TABLE blocks (
    block_id            BIGINT       NOT NULL AUTO_INCREMENT,
    user_id             BIGINT       NOT NULL,
    type                VARCHAR(20)  NOT NULL COMMENT 'SPENDING / GOAL / FIXED',
    name                VARCHAR(50)  NOT NULL,
    icon                VARCHAR(50)  NULL,
    color               VARCHAR(1)   NULL COMMENT 'I / O / T / S / Z / J / L. NULL이면 유형별 기본색',
    balance             BIGINT       NOT NULL DEFAULT 0,
    is_default          TINYINT(1)   NOT NULL DEFAULT 0 COMMENT '기본 사용형 블록, 삭제 불가',
    target_amount       BIGINT       NULL COMMENT '목표형만',
    start_date          DATE         NOT NULL,
    due_date            DATE         NULL COMMENT '사용형=기간 끝, 목표형=기한',
    rule                JSON         NULL COMMENT 'pay_day, pay_amount, monthly_target, match_condition',
    status              VARCHAR(20)  NOT NULL DEFAULT 'SAFE' COMMENT 'SAFE / CAUTION / DANGER',
    created_by          VARCHAR(10)  NOT NULL DEFAULT 'USER' COMMENT 'AI / USER',
    display_order       INT          NOT NULL DEFAULT 0,
    version             BIGINT       NOT NULL DEFAULT 0 COMMENT '@Version 낙관적 잠금',
    deleted_at          DATETIME(6)  NULL,
    created_at          DATETIME(6)  NOT NULL,
    updated_at          DATETIME(6)  NOT NULL,
    PRIMARY KEY (block_id),
    KEY idx_blocks_user_deleted (user_id, deleted_at),
    CONSTRAINT fk_blocks_user FOREIGN KEY (user_id) REFERENCES users (user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 카테고리 → 블록 연결 (F-21 반영 우선순위 2). 카테고리 하나는 사용자별 블록 하나에만
CREATE TABLE block_categories (
    block_category_id   BIGINT       NOT NULL AUTO_INCREMENT,
    user_id             BIGINT       NOT NULL,
    block_id            BIGINT       NOT NULL,
    category_id         BIGINT       NOT NULL,
    created_at          DATETIME(6)  NOT NULL,
    PRIMARY KEY (block_category_id),
    UNIQUE KEY uk_block_categories_user_category (user_id, category_id),
    CONSTRAINT fk_block_categories_user     FOREIGN KEY (user_id)     REFERENCES users (user_id),
    CONSTRAINT fk_block_categories_block    FOREIGN KEY (block_id)    REFERENCES blocks (block_id),
    CONSTRAINT fk_block_categories_category FOREIGN KEY (category_id) REFERENCES categories (category_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE block_status_logs (
    block_status_log_id BIGINT       NOT NULL AUTO_INCREMENT,
    block_id            BIGINT       NOT NULL,
    from_status         VARCHAR(20)  NOT NULL,
    to_status           VARCHAR(20)  NOT NULL,
    reason              VARCHAR(255) NULL,
    created_at          DATETIME(6)  NOT NULL COMMENT '= changed_at',
    PRIMARY KEY (block_status_log_id),
    KEY idx_block_status_logs_block (block_id, created_at),
    CONSTRAINT fk_block_status_logs_block FOREIGN KEY (block_id) REFERENCES blocks (block_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 나눌 돈(대기 자금, API 명세 v4 6-1장). 블록 잔액 합 + 대기 자금 합 = 연동 계좌 실제 잔액
CREATE TABLE waiting_funds (
    waiting_fund_id       BIGINT       NOT NULL AUTO_INCREMENT,
    user_id               BIGINT       NOT NULL,
    source                VARCHAR(20)  NOT NULL COMMENT 'SAVING / REGULAR_INCOME / EXTRA_INCOME / OTHER',
    label                 VARCHAR(50)  NOT NULL COMMENT '홈 카드 제목 (절약분, 정기 입금 · 월급 등)',
    description           VARCHAR(100) NULL COMMENT '9월 절약 확정, 10월 12일 입금 등',
    amount                BIGINT       NOT NULL COMMENT '남은 금액. 0이면 목록에서 빠짐',
    original_amount       BIGINT       NOT NULL,
    source_transaction_id BIGINT       NULL COMMENT '입금 거래 (FK는 거래 기능이 붙을 때 추가)',
    saving_goal_id        BIGINT       NULL COMMENT '절약 목표 확정 (FK는 절약 목표 기능이 붙을 때 추가)',
    income_source_id      BIGINT       NULL COMMENT '입금원 (income_sources 테이블 추가 후 FK)',
    breakdown             JSON         NULL COMMENT '절약분 카테고리별 내역 [{label, amount}]',
    cleared_at            DATETIME(6)  NULL COMMENT '다 나눈 시각',
    version               BIGINT       NOT NULL DEFAULT 0 COMMENT '@Version 낙관적 잠금',
    created_at            DATETIME(6)  NOT NULL,
    updated_at            DATETIME(6)  NOT NULL,
    PRIMARY KEY (waiting_fund_id),
    KEY idx_waiting_funds_user_amount (user_id, amount),
    KEY idx_waiting_funds_source_transaction (source_transaction_id),
    CONSTRAINT fk_waiting_funds_user FOREIGN KEY (user_id) REFERENCES users (user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 보내는 쪽(from)과 받는 쪽(to)은 각각 블록이나 나눌 돈 중 하나. 둘 다 없는 경우는 서비스에서 막는다
CREATE TABLE block_transfers (
    block_transfer_id     BIGINT       NOT NULL AUTO_INCREMENT,
    from_block_id         BIGINT       NULL,
    to_block_id           BIGINT       NULL,
    from_waiting_fund_id  BIGINT       NULL COMMENT '나눌 돈에서 배분',
    to_waiting_fund_id    BIGINT       NULL COMMENT '블록 삭제 시 나눌 돈으로 반환',
    amount                BIGINT       NOT NULL,
    reason                VARCHAR(20)  NOT NULL COMMENT 'MANUAL / SAVING / AI / ALLOCATION / SUGGESTION / UNDO',
    created_at            DATETIME(6)  NOT NULL COMMENT '= executed_at',
    PRIMARY KEY (block_transfer_id),
    CONSTRAINT fk_block_transfers_from      FOREIGN KEY (from_block_id)        REFERENCES blocks (block_id),
    CONSTRAINT fk_block_transfers_to        FOREIGN KEY (to_block_id)          REFERENCES blocks (block_id),
    CONSTRAINT fk_block_transfers_from_fund FOREIGN KEY (from_waiting_fund_id) REFERENCES waiting_funds (waiting_fund_id),
    CONSTRAINT fk_block_transfers_to_fund   FOREIGN KEY (to_waiting_fund_id)   REFERENCES waiting_funds (waiting_fund_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- ---------------------------------------------------------------------
-- 5. 거래 (F-19, F-20, F-21, F-25, F-26)
-- ---------------------------------------------------------------------

CREATE TABLE transactions (
    transaction_id      BIGINT        NOT NULL AUTO_INCREMENT,
    user_id             BIGINT        NOT NULL,
    linked_account_id   BIGINT        NULL COMMENT '현금 빠른 입력은 NULL',
    occurred_at         DATETIME(6)   NOT NULL,
    amount              BIGINT        NOT NULL,
    direction           VARCHAR(5)    NOT NULL COMMENT 'IN / OUT',
    merchant_or_payee   VARCHAR(255)  NULL COMMENT '카드=가맹점명(resMemberStoreName), 은행=적요(resAccountDesc3)만. 받는 사람 이름도 마스킹하지 않는다',
    merchant_type       VARCHAR(100)  NULL COMMENT '[v5] 카드 가맹점 업종(resMemberStoreType). 은행·현금은 NULL. AI 재분류 때 다시 보냄',
    balance_after       BIGINT        NULL COMMENT 'AI로 보내지 않음',
    source              VARCHAR(20)   NOT NULL COMMENT 'CODEF / NOTIFICATION / MANUAL',
    status              VARCHAR(20)   NOT NULL COMMENT 'PROVISIONAL(BE만) / CONFIRMED / NEEDS_REVIEW',
    category_id         BIGINT        NULL COMMENT '분류 전·질문 대기·카테고리 없는 거래(입금·카드대금·현금 인출)는 NULL',
    classify_stage      TINYINT       NULL COMMENT '1 사전·규칙 / 2 퍼지 / 3 임베딩 / 4 Jeff. 못 정하면 NULL',
    confidence          DECIMAL(4,3)  NULL COMMENT '0~1',
    context_tag         VARCHAR(30)   NULL COMMENT 'LATE_NIGHT_FOOD 답 코드 (값 목록 미정)',
    classified_by       VARCHAR(10)   NULL COMMENT 'AUTO / USER / RULE. [v5] NULL = AI 분류 전(서버 다운 등) → 다음 동기화 때 재분류 대상',
    block_id            BIGINT        NULL COMMENT '미반영 NULL',
    block_amount        BIGINT        NULL COMMENT '반영 블록에서 실제로 뺀 금액. 블록이 0에서 멈추면 거래 금액보다 작다. 되돌릴 때 이만큼만 돌려준다 (F-21)',
    fund_amount         BIGINT        NULL COMMENT '블록이 0에서 멈춰 모자란 금액 중 나눌 돈에서 뺀 금액. 되돌릴 때 나눌 돈(남은 돈)으로 돌려준다 (#59)',
    excluded            TINYINT(1)    NOT NULL DEFAULT 0 COMMENT '소비 제외: 입금·카드대금·현금 인출·본인 계좌 이동(AI excluded 또는 BE 판정)',
    check_card_duplicate TINYINT(1)   NOT NULL DEFAULT 0 COMMENT '체크카드 결제의 은행 쪽 출금. 카드 승인과 같은 결제라 소비 제외하고 거래 목록에서 뺀다',
    is_canceled         TINYINT(1)    NOT NULL DEFAULT 0 COMMENT 'resCancelYN=1 또는 KB 취소전표(음수). 부분취소는 amount에서 차감',
    saving_included     TINYINT(1)    NOT NULL DEFAULT 0 COMMENT '야근으로 답해 절약 후보에서 뺀 거래를 사용자가 다시 넣음 (F-02)',
    external_key        VARCHAR(255)  NULL COMMENT '[v5] CODEF 중복 판정 키. 카드=기관+승인번호+승인일시, 은행=계좌+거래일시+금액+적요 해시. 취소 건은 같은 키로 기존 행 갱신',
    created_at          DATETIME(6)   NOT NULL,
    updated_at          DATETIME(6)   NOT NULL,
    PRIMARY KEY (transaction_id),
    UNIQUE KEY uk_transactions_external_key (user_id, external_key),
    KEY idx_transactions_user_occurred (user_id, occurred_at),
    KEY idx_transactions_user_status (user_id, status),
    KEY idx_transactions_unclassified (user_id, classified_by),
    CONSTRAINT fk_transactions_user     FOREIGN KEY (user_id)           REFERENCES users (user_id),
    CONSTRAINT fk_transactions_account  FOREIGN KEY (linked_account_id) REFERENCES linked_accounts (linked_account_id),
    CONSTRAINT fk_transactions_category FOREIGN KEY (category_id)       REFERENCES categories (category_id),
    CONSTRAINT fk_transactions_block    FOREIGN KEY (block_id)          REFERENCES blocks (block_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE receivables (
    receivable_id       BIGINT       NOT NULL AUTO_INCREMENT,
    user_id             BIGINT       NOT NULL,
    transaction_id      BIGINT       NOT NULL,
    amount              BIGINT       NOT NULL,
    settled             TINYINT(1)   NOT NULL DEFAULT 0,
    created_at          DATETIME(6)  NOT NULL,
    updated_at          DATETIME(6)  NOT NULL,
    PRIMARY KEY (receivable_id),
    CONSTRAINT fk_receivables_user        FOREIGN KEY (user_id)        REFERENCES users (user_id),
    CONSTRAINT fk_receivables_transaction FOREIGN KEY (transaction_id) REFERENCES transactions (transaction_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 더치페이 (N-06). 거래는 그대로 두고, 묶인 결제·받은 돈은 여기서만 연결한다
CREATE TABLE dutch_pays (
    dutch_pay_id        BIGINT       NOT NULL AUTO_INCREMENT,
    user_id             BIGINT       NOT NULL,
    my_share            BIGINT       NULL COMMENT '사용자가 정한 내 몫 합. NULL이면 결제 합 - 받은 돈(0 밑으로는 안 감)',
    waiting_fund_id     BIGINT       NULL COMMENT '받은 돈 중 블록에 돌려놓고 남은 돈을 넣은 나눌 돈',
    buffer_amount       BIGINT       NULL COMMENT '그 나눌 돈에 넣은 금액. 수정·해제 때 이만큼 되돌린다',
    version             BIGINT       NOT NULL DEFAULT 0 COMMENT '@Version 낙관적 잠금',
    created_at          DATETIME(6)  NOT NULL,
    updated_at          DATETIME(6)  NOT NULL,
    PRIMARY KEY (dutch_pay_id),
    KEY idx_dutch_pays_user (user_id),
    CONSTRAINT fk_dutch_pays_user         FOREIGN KEY (user_id)         REFERENCES users (user_id),
    CONSTRAINT fk_dutch_pays_waiting_fund FOREIGN KEY (waiting_fund_id) REFERENCES waiting_funds (waiting_fund_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE dutch_pay_transactions (
    dutch_pay_transaction_id BIGINT      NOT NULL AUTO_INCREMENT,
    dutch_pay_id             BIGINT      NOT NULL,
    transaction_id           BIGINT      NOT NULL COMMENT '결제(OUT) 또는 받은 돈(IN). 거래 하나는 더치페이 하나에만',
    my_share                 BIGINT      NULL COMMENT '결제 건의 내 몫(받은 돈을 결제 금액 비율로 뺀 값). 받은 돈 건은 NULL',
    block_id                 BIGINT      NULL COMMENT '결제 건에서 받은 돈을 돌려놓은 블록(그 결제가 반영된 블록). 블록 미반영·받은 돈 건은 NULL',
    returned_amount          BIGINT      NULL COMMENT '그 블록에 돌려놓은 금액(결제 금액 - 내 몫). 수정·해제 때 이만큼 되돌린다',
    created_at               DATETIME(6) NOT NULL,
    PRIMARY KEY (dutch_pay_transaction_id),
    UNIQUE KEY uk_dutch_pay_transactions_transaction (transaction_id),
    KEY idx_dutch_pay_transactions_dutch_pay (dutch_pay_id),
    CONSTRAINT fk_dutch_pay_transactions_dutch_pay   FOREIGN KEY (dutch_pay_id)   REFERENCES dutch_pays (dutch_pay_id),
    CONSTRAINT fk_dutch_pay_transactions_transaction FOREIGN KEY (transaction_id) REFERENCES transactions (transaction_id),
    CONSTRAINT fk_dutch_pay_transactions_block       FOREIGN KEY (block_id)       REFERENCES blocks (block_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- ---------------------------------------------------------------------
-- 6. 절약 목표 (F-03, F-05)
-- ---------------------------------------------------------------------

CREATE TABLE saving_goals (
    saving_goal_id      BIGINT       NOT NULL AUTO_INCREMENT,
    user_id             BIGINT       NOT NULL,
    category_id         BIGINT       NOT NULL,
    base_amount         BIGINT       NOT NULL COMMENT '기준 지출액 = 지난달 지출',
    base_count          INT          NOT NULL DEFAULT 0 COMMENT '기준 횟수 = 지난달 결제 건수',
    target_amount       BIGINT       NOT NULL COMMENT '목표 지출액. 횟수로 정했으면 서버가 계산',
    target_count        INT          NULL COMMENT '목표 횟수. 금액으로만 정했으면 NULL',
    actual_amount       BIGINT       NULL COMMENT '확정 때 실제 지출액',
    actual_count        INT          NULL COMMENT '확정 때 실제 결제 횟수. 기록 전에 확정했으면 NULL',
    start_date          DATE         NOT NULL,
    end_date            DATE         NOT NULL,
    status              VARCHAR(20)  NOT NULL DEFAULT 'ACTIVE' COMMENT 'ACTIVE / CONFIRMED / CANCELED (ALLOCATED는 응답 때 계산)',
    linked_block_id     BIGINT       NULL COMMENT '확정 절약액을 먼저 채울 목표형 블록',
    suggestion_id       BIGINT       NULL COMMENT '만든 절약 후보',
    confirmed_saving    BIGINT       NULL COMMENT '기준 - 실제 (0 미만이면 0)',
    waiting_fund_id     BIGINT       NULL COMMENT '확정 때 만든 절약분 나눌 돈',
    confirmed_at        DATETIME(6)  NULL,
    active_key          VARCHAR(50)  NULL COMMENT '진행 중일 때만 "사용자ID:카테고리ID". 같은 카테고리 진행 중 목표 중복 방지',
    version             BIGINT       NOT NULL DEFAULT 0 COMMENT '@Version 낙관적 잠금',
    created_at          DATETIME(6)  NOT NULL,
    updated_at          DATETIME(6)  NOT NULL,
    PRIMARY KEY (saving_goal_id),
    UNIQUE KEY uk_saving_goals_active_key (active_key),
    KEY idx_saving_goals_user_status (user_id, status),
    CONSTRAINT fk_saving_goals_user     FOREIGN KEY (user_id)         REFERENCES users (user_id),
    CONSTRAINT fk_saving_goals_category FOREIGN KEY (category_id)     REFERENCES categories (category_id),
    CONSTRAINT fk_saving_goals_block    FOREIGN KEY (linked_block_id) REFERENCES blocks (block_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- ---------------------------------------------------------------------
-- 7. 맥락 질문 (F-15)
-- ---------------------------------------------------------------------

-- "묻지 않기" 규칙. AI는 이 목록을 모르고, BE가 AI 응답(needsQuestion=true)을 받은 뒤 여기 맞으면 질문 대신 바로 적용한다
CREATE TABLE context_rules (
    context_rule_id     BIGINT       NOT NULL AUTO_INCREMENT,
    user_id             BIGINT       NOT NULL,
    question_type       VARCHAR(30)  NOT NULL COMMENT '[v5] 어떤 질문을 대신하는 규칙인지 (UNKNOWN_ITEM / PERSONAL_TRANSFER / LOW_CONFIDENCE / LATE_NIGHT_FOOD)',
    `match`             JSON         NOT NULL COMMENT '가맹점+시간대 또는 수취인',
    category_id         BIGINT       NULL COMMENT '[v5] 적용할 카테고리 (LATE_NIGHT_FOOD는 NULL)',
    tag                 VARCHAR(30)  NULL COMMENT '[v5 NULL 허용] 적용할 context_tag (LATE_NIGHT_FOOD만)',
    created_at          DATETIME(6)  NOT NULL,
    PRIMARY KEY (context_rule_id),
    KEY idx_context_rules_user_type (user_id, question_type),
    CONSTRAINT fk_context_rules_user     FOREIGN KEY (user_id)     REFERENCES users (user_id),
    CONSTRAINT fk_context_rules_category FOREIGN KEY (category_id) REFERENCES categories (category_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 거래 1건당 질문 최대 1개 (AI 응답의 questionType이 하나라서)
CREATE TABLE context_questions (
    context_question_id BIGINT       NOT NULL AUTO_INCREMENT,
    user_id             BIGINT       NOT NULL COMMENT '[v5] 하루 3건 제한 집계용',
    transaction_id      BIGINT       NOT NULL,
    type                VARCHAR(30)  NOT NULL COMMENT '[v5] UNKNOWN_ITEM(구 EASY_PAY) / PERSONAL_TRANSFER / LOW_CONFIDENCE / LATE_NIGHT_FOOD',
    options             JSON         NOT NULL COMMENT '[v5] AI questionOptions 그대로. 맨 앞이 가장 그럴듯한 답, 최대 5개. "직접 적기"는 FE가 붙임',
    status              VARCHAR(20)  NOT NULL DEFAULT 'PENDING' COMMENT '[v5] PENDING(발송 대기) / SENT / ANSWERED / EXPIRED',
    sent_at             DATETIME(6)  NULL COMMENT '[v5] 푸시 발송 시각. 23~07시는 보류 후 아침에 발송',
    answer_tag          VARCHAR(30)  NULL COMMENT '고른 답 코드: 카테고리 코드 또는 context_tag 값',
    answered_at         DATETIME(6)  NULL,
    context_rule_id     BIGINT       NULL COMMENT '답하면서 "다음부터 자동 적용"을 고른 경우 만든 규칙',
    created_at          DATETIME(6)  NOT NULL,
    updated_at          DATETIME(6)  NOT NULL,
    PRIMARY KEY (context_question_id),
    UNIQUE KEY uk_context_questions_transaction (transaction_id),
    KEY idx_context_questions_user_status (user_id, status, sent_at),
    CONSTRAINT fk_context_questions_user        FOREIGN KEY (user_id)         REFERENCES users (user_id),
    CONSTRAINT fk_context_questions_transaction FOREIGN KEY (transaction_id)  REFERENCES transactions (transaction_id),
    CONSTRAINT fk_context_questions_rule        FOREIGN KEY (context_rule_id) REFERENCES context_rules (context_rule_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- ---------------------------------------------------------------------
-- 8. 알림 (F-09, F-10, F-22, F-25)
-- ---------------------------------------------------------------------

-- 알림 설정 (v4 9장 14 화면). 사용자당 한 행, 없으면 기본값으로 본다
-- 받는 시간 기본값은 기능명세서 F-22(07~23시)를 따른다 (v4 13장 TBD)
CREATE TABLE notification_settings (
    notification_setting_id       BIGINT      NOT NULL AUTO_INCREMENT,
    user_id                       BIGINT      NOT NULL,
    push_enabled                  TINYINT(1)  NOT NULL DEFAULT 1,
    context_enabled               TINYINT(1)  NOT NULL DEFAULT 1,
    context_frequency             VARCHAR(20) NOT NULL DEFAULT 'MAX_3_PER_DAY' COMMENT 'EACH_SYNC / MAX_3_PER_DAY / DAILY_DIGEST',
    quiet_start                   TIME        NOT NULL DEFAULT '23:00:00',
    quiet_end                     TIME        NOT NULL DEFAULT '07:00:00',
    burn_rate_enabled             TINYINT(1)  NOT NULL DEFAULT 1,
    fixed_shortage_enabled        TINYINT(1)  NOT NULL DEFAULT 1 COMMENT '긴급. 끌 때 한 번 확인받는다',
    goal_behind_enabled           TINYINT(1)  NOT NULL DEFAULT 1,
    saving_report_enabled         TINYINT(1)  NOT NULL DEFAULT 1,
    marketing_enabled             TINYINT(1)  NOT NULL DEFAULT 0 COMMENT 'MARKETING 동의가 있어야 켤 수 있다',
    daily_guide_time              TIME        NOT NULL DEFAULT '08:00:00',
    lock_screen_hide_amount       TINYINT(1)  NOT NULL DEFAULT 0,
    urgent_off_confirmed          TINYINT(1)  NOT NULL DEFAULT 0,
    created_at                    DATETIME(6) NOT NULL,
    updated_at                    DATETIME(6) NOT NULL,
    PRIMARY KEY (notification_setting_id),
    UNIQUE KEY uk_notification_settings_user (user_id),
    CONSTRAINT fk_notification_settings_user FOREIGN KEY (user_id) REFERENCES users (user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 알림함 (v4 9장). 30일이 지나면 지운다. 분류(경고·질문·소식)와 긴급 여부는 type으로 정한다
CREATE TABLE notifications (
    notification_id     BIGINT       NOT NULL AUTO_INCREMENT,
    user_id             BIGINT       NOT NULL,
    type                VARCHAR(30)  NOT NULL COMMENT 'CONTEXT_QUESTION / BURN_RATE / GOAL_ACHIEVED / REPORT 등 (v4 9장)',
    title               VARCHAR(255) NOT NULL,
    body                VARCHAR(500) NULL,
    ref_id              BIGINT       NULL COMMENT '눌렀을 때 열 대상 ID (질문이면 context_question_id)',
    read_at             DATETIME(6)  NULL,
    push_status         VARCHAR(10)  NULL COMMENT 'HELD(받지 않는 시간이라 미룸) / SENT / SKIPPED(설정·건수로 안 보냄) / FAILED',
    pushed_at           DATETIME(6)  NULL,
    created_at          DATETIME(6)  NOT NULL,
    PRIMARY KEY (notification_id),
    KEY idx_notifications_user_created (user_id, created_at),
    KEY idx_notifications_push (push_status, created_at),
    CONSTRAINT fk_notifications_user FOREIGN KEY (user_id) REFERENCES users (user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE notification_logs (
    notification_log_id BIGINT       NOT NULL AUTO_INCREMENT,
    user_id             BIGINT       NOT NULL,
    notification_id     BIGINT       NULL COMMENT '보낸 알림. 알림이 30일 뒤 지워져도 기록은 남는다',
    type                VARCHAR(30)  NOT NULL,
    sent_at             DATETIME(6)  NOT NULL,
    delivered           TINYINT(1)   NOT NULL DEFAULT 0,
    push_token          VARCHAR(255) NULL,
    created_at          DATETIME(6)  NOT NULL,
    PRIMARY KEY (notification_log_id),
    KEY idx_notification_logs_user_sent (user_id, sent_at),
    CONSTRAINT fk_notification_logs_user FOREIGN KEY (user_id) REFERENCES users (user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE push_tokens (
    push_token_id       BIGINT       NOT NULL AUTO_INCREMENT,
    user_id             BIGINT       NOT NULL,
    token               VARCHAR(255) NOT NULL COMMENT 'Expo push token',
    device_id           VARCHAR(100) NULL,
    created_at          DATETIME(6)  NOT NULL,
    updated_at          DATETIME(6)  NOT NULL,
    PRIMARY KEY (push_token_id),
    UNIQUE KEY uk_push_tokens_token (token),
    CONSTRAINT fk_push_tokens_user FOREIGN KEY (user_id) REFERENCES users (user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE notification_app_whitelist (
    notification_app_whitelist_id BIGINT       NOT NULL AUTO_INCREMENT,
    package_name                  VARCHAR(150) NOT NULL,
    institution                   VARCHAR(50)  NOT NULL,
    parser_version                VARCHAR(20)  NOT NULL,
    created_at                    DATETIME(6)  NOT NULL,
    updated_at                    DATETIME(6)  NOT NULL,
    PRIMARY KEY (notification_app_whitelist_id),
    UNIQUE KEY uk_whitelist_package (package_name)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- ---------------------------------------------------------------------
-- 9. 초불이의 방 (F-16). 대화 기록은 AI 서버 DB에 두고, 돈이 움직이는 제안만 여기 둔다
-- ---------------------------------------------------------------------

CREATE TABLE coach_proposals (
    coach_proposal_id   BIGINT       NOT NULL AUTO_INCREMENT,
    user_id             BIGINT       NOT NULL,
    from_block_id       BIGINT       NOT NULL,
    to_block_id         BIGINT       NOT NULL,
    amount              BIGINT       NOT NULL,
    preview             JSON         NOT NULL COMMENT '제안 카드에 보여 준 숫자 (수락 때 블록 version 비교)',
    status              VARCHAR(20)  NOT NULL DEFAULT 'PENDING' COMMENT 'PENDING / ACCEPTED / REJECTED / UNDONE (만료는 expires_at으로 계산)',
    transfer_id         BIGINT       NULL COMMENT '수락해서 옮긴 이동',
    result              JSON         NULL COMMENT '옮긴 뒤 잔액',
    undo_transfer_id    BIGINT       NULL COMMENT '되돌린 이동',
    undo_result         JSON         NULL COMMENT '되돌린 뒤 잔액',
    expires_at          DATETIME(6)  NOT NULL,
    created_at          DATETIME(6)  NOT NULL,
    updated_at          DATETIME(6)  NOT NULL,
    PRIMARY KEY (coach_proposal_id),
    KEY idx_coach_proposals_user (user_id, created_at),
    CONSTRAINT fk_coach_proposals_user          FOREIGN KEY (user_id)          REFERENCES users (user_id),
    CONSTRAINT fk_coach_proposals_from_block    FOREIGN KEY (from_block_id)    REFERENCES blocks (block_id),
    CONSTRAINT fk_coach_proposals_to_block      FOREIGN KEY (to_block_id)      REFERENCES blocks (block_id),
    CONSTRAINT fk_coach_proposals_transfer      FOREIGN KEY (transfer_id)      REFERENCES block_transfers (block_transfer_id),
    CONSTRAINT fk_coach_proposals_undo_transfer FOREIGN KEY (undo_transfer_id) REFERENCES block_transfers (block_transfer_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- ---------------------------------------------------------------------
-- 절약 후보 (F-02). 후보는 조회 때마다 계산하고, ID와 관심 없음·목표 설정 상태만 남긴다
-- ---------------------------------------------------------------------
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

-- ---------------------------------------------------------------------
-- 카테고리 시드 (F-20 초기 12개 + 이체 유형 4개)
-- ---------------------------------------------------------------------
INSERT INTO categories (code, name, category_type, display_order, created_at, updated_at) VALUES
    ('FOOD',            '식비',              'EXPENSE',   1, NOW(6), NOW(6)),
    ('DELIVERY_DINING', '배달/외식',         'EXPENSE',   2, NOW(6), NOW(6)),
    ('CAFE',            '카페/간식',         'EXPENSE',   3, NOW(6), NOW(6)),
    ('TRANSPORT',       '교통',              'EXPENSE',   4, NOW(6), NOW(6)),
    ('HOUSING',         '주거/관리비',       'EXPENSE',   5, NOW(6), NOW(6)),
    ('TELECOM',         '통신',              'EXPENSE',   6, NOW(6), NOW(6)),
    ('LIVING',          '생활/생필품',       'EXPENSE',   7, NOW(6), NOW(6)),
    ('SHOPPING',        '쇼핑/의류',         'EXPENSE',   8, NOW(6), NOW(6)),
    ('LEISURE',         '문화/여가',         'EXPENSE',   9, NOW(6), NOW(6)),
    ('HEALTH',          '의료/건강',         'EXPENSE',  10, NOW(6), NOW(6)),
    ('SUBSCRIPTION',    '구독료',            'EXPENSE',  11, NOW(6), NOW(6)),
    ('ETC',             '기타',              'EXPENSE',  12, NOW(6), NOW(6)),
    ('DUTCH_PAY',       '더치페이',          'TRANSFER', 13, NOW(6), NOW(6)),
    ('GIFT',            '선물/경조사',       'TRANSFER', 14, NOW(6), NOW(6)),
    ('LOAN_OUT',        '빌려준 돈',         'TRANSFER', 15, NOW(6), NOW(6)),
    ('SELF_TRANSFER',   '자기 계좌 간 이동', 'TRANSFER', 16, NOW(6), NOW(6));

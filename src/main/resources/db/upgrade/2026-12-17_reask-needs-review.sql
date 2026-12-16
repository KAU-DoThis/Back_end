-- =====================================================================
-- 질문 없이 '확인 필요'로 남은 거래를 다시 분류해 질문을 만들기 위한 일회성 SQL (MySQL 8.x)
-- 예전에는 거래일이 7일 넘게 지난 거래에 질문을 만들지 않아, 첫 연동 때 가져온 지난 거래가 답할 방법 없이 남았다.
-- 자동 분류(AUTO) 표시를 지우면 다음 동기화가 이 거래들을 AI로 다시 보내 질문을 만든다(지난 거래라 알림은 남기지 않는다).
-- 칸을 바꾸지 않으므로 배포 전후 아무 때나 실행해도 된다. 배포 뒤에 실행해야 지난 거래에도 질문이 생긴다.
--
-- 실행: mysql -u <user> -p <database> < 2026-12-17_reask-needs-review.sql
-- =====================================================================

SET NAMES utf8mb4;

UPDATE transactions t
SET t.classified_by = NULL
WHERE t.status = 'NEEDS_REVIEW'
  AND t.classified_by = 'AUTO'
  AND t.is_canceled = 0
  AND t.check_card_duplicate = 0
  AND NOT EXISTS (SELECT 1 FROM context_questions q WHERE q.transaction_id = t.transaction_id);

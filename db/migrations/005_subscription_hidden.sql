-- 구독 목록에서 숨긴 항목 표시(8주차 보완). 금액을 직접 입력하지 않고 숨기기만 한 행도 저장할 수 있도록 amount를 NULL 허용으로 바꾼다.
-- 기존 데이터는 지우거나 바꾸지 않는다
USE subguard;

ALTER TABLE subscriptions
    MODIFY amount DECIMAL(12, 2) NULL,
    ADD COLUMN hidden_at TIMESTAMP NULL;

-- 캘린더 수동 등록·해지 추천(12주차): 직접 등록한 구독의 결제 주기와 기준 결제일, 구독별 이용 빈도를 저장한다.
-- billing_cycle이 있는 행이 '직접 등록한 구독'이고, billing_anchor부터 주기마다 결제된다(billing_day는 그 날짜의 일).
-- usage_level은 사용자가 표시한 이용 빈도(OFTEN 자주 씀, SOMETIMES 가끔, RARELY 거의 안 씀)로 해지 추천에 쓴다.
-- 새 열만 추가하고 기존 데이터는 지우거나 바꾸지 않는다
USE subguard;

ALTER TABLE subscriptions
    ADD COLUMN billing_cycle ENUM('WEEKLY', 'MONTHLY', 'QUARTERLY', 'YEARLY') NULL AFTER billing_day,
    ADD COLUMN billing_anchor DATE NULL AFTER billing_cycle,
    ADD COLUMN usage_level ENUM('OFTEN', 'SOMETIMES', 'RARELY') NULL AFTER confidence;

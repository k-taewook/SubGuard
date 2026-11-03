-- 미확인 결제 확인(10주차): 사용자가 '이 결제는 어떤 서비스'라고 지정한 내용을 사용자별로 저장한다.
-- App Store처럼 한 창구로 여러 앱을 결제하면 금액별로 지정하므로 amount를 둔다(NULL이면 금액과 무관하게 적용).
-- 지금까지 쓰지 않던 표라 기존 데이터는 지우거나 바꾸지 않는다(이름 전체 유일 제약만 사용자별로 바꿈)
USE subguard;

ALTER TABLE merchant_mapping
    ADD COLUMN user_id BIGINT NULL AFTER id,
    ADD COLUMN amount DECIMAL(12, 2) NULL AFTER normalized_name,
    ADD COLUMN created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    DROP INDEX raw_name,
    ADD INDEX idx_merchant_mapping_user (user_id),
    ADD CONSTRAINT fk_merchant_mapping_user FOREIGN KEY (user_id) REFERENCES users (id);

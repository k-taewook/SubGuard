-- 기존 DB에 수집 메일 메타데이터 테이블 추가 (5주차)
USE subguard;

CREATE TABLE IF NOT EXISTS email_receipts (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    user_id BIGINT NOT NULL,
    provider ENUM('GMAIL', 'NAVER') NOT NULL,
    external_id VARCHAR(255) NOT NULL,
    sender VARCHAR(255),
    subject VARCHAR(500),
    snippet VARCHAR(500),
    received_at TIMESTAMP NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_email_receipts_user FOREIGN KEY (user_id) REFERENCES users (id),
    UNIQUE KEY uk_email_receipts_user_provider_external (user_id, provider, external_id)
);

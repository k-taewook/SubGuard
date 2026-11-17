-- SubGuard MySQL 스키마 (사용자/구독/결제이력/가맹점명 매핑/수집 메일 메타데이터)
CREATE DATABASE IF NOT EXISTS subguard CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
USE subguard;

CREATE TABLE IF NOT EXISTS users (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    email VARCHAR(255) NOT NULL UNIQUE,
    name VARCHAR(100),
    google_sub VARCHAR(255) UNIQUE,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

-- 사용자가 직접 지정한 '이 결제는 어떤 서비스'(미확인 결제 확인). amount가 있으면 그 금액의 결제에만 적용(App Store 등)
CREATE TABLE IF NOT EXISTS merchant_mapping (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    user_id BIGINT NULL,
    raw_name VARCHAR(255) NOT NULL,
    normalized_name VARCHAR(255) NOT NULL,
    amount DECIMAL(12, 2) NULL,
    category VARCHAR(50),
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    INDEX idx_merchant_mapping_user (user_id),
    CONSTRAINT fk_merchant_mapping_user FOREIGN KEY (user_id) REFERENCES users (id)
);

CREATE TABLE IF NOT EXISTS subscriptions (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    user_id BIGINT NOT NULL,
    merchant_name VARCHAR(255) NOT NULL,
    -- 사용자가 직접 입력한 금액(없을 수 있음). 구독 목록에서 숨긴 항목은 hidden_at에 숨긴 시각
    amount DECIMAL(12, 2) NULL,
    billing_day INT,
    -- 직접 등록한 구독: billing_anchor부터 billing_cycle마다 결제(billing_cycle이 없으면 등록한 구독이 아님)
    billing_cycle ENUM('WEEKLY', 'MONTHLY', 'QUARTERLY', 'YEARLY') NULL,
    billing_anchor DATE NULL,
    category VARCHAR(50),
    status ENUM('ACTIVE', 'CANCELLED') NOT NULL DEFAULT 'ACTIVE',
    detection_source ENUM('EMAIL', 'CSV', 'MANUAL', 'CHATBOT') NOT NULL DEFAULT 'MANUAL',
    confidence DOUBLE,
    -- 사용자가 표시한 이용 빈도(해지 추천에 사용): OFTEN 자주 씀, SOMETIMES 가끔, RARELY 거의 안 씀
    usage_level ENUM('OFTEN', 'SOMETIMES', 'RARELY') NULL,
    hidden_at TIMESTAMP NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    CONSTRAINT fk_subscriptions_user FOREIGN KEY (user_id) REFERENCES users (id)
);

CREATE TABLE IF NOT EXISTS payment_history (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    user_id BIGINT NOT NULL,
    subscription_id BIGINT,
    merchant_raw_name VARCHAR(255) NOT NULL,
    amount DECIMAL(12, 2) NOT NULL,
    paid_at DATE NOT NULL,
    source ENUM('EMAIL', 'CSV') NOT NULL,
    is_anomaly BOOLEAN NOT NULL DEFAULT FALSE,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_payment_history_user FOREIGN KEY (user_id) REFERENCES users (id),
    CONSTRAINT fk_payment_history_subscription FOREIGN KEY (subscription_id) REFERENCES subscriptions (id)
);

CREATE TABLE IF NOT EXISTS email_receipts (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    user_id BIGINT NOT NULL,
    provider ENUM('GMAIL', 'NAVER') NOT NULL,
    external_id VARCHAR(255) NOT NULL,
    sender VARCHAR(255),
    subject VARCHAR(500),
    snippet VARCHAR(500),
    received_at TIMESTAMP NULL,
    -- 메일 본문에서 추출한 값(본문 자체는 저장하지 않음). extracted_at이 NULL이면 아직 추출 전
    merchant VARCHAR(255) NULL,
    amount DECIMAL(12, 2) NULL,
    currency VARCHAR(3) NULL,
    billed_on DATE NULL,
    next_billing_on DATE NULL,
    -- PAID(결제 완료) / SCHEDULED(결제 예고: 가격 변경·결제 예정) / OTHER
    mail_type VARCHAR(20) NULL,
    extracted_at TIMESTAMP NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_email_receipts_user FOREIGN KEY (user_id) REFERENCES users (id),
    UNIQUE KEY uk_email_receipts_user_provider_external (user_id, provider, external_id)
);

CREATE INDEX idx_subscriptions_user_id ON subscriptions (user_id);
CREATE INDEX idx_payment_history_user_id ON payment_history (user_id);

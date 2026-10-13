-- 기존 DB에 메일 본문에서 추출한 가맹점·금액·결제일 열 추가 (7주차). 기존 데이터는 그대로 두고 열만 추가한다
USE subguard;

ALTER TABLE email_receipts
    ADD COLUMN merchant VARCHAR(255) NULL,
    ADD COLUMN amount DECIMAL(12, 2) NULL,
    ADD COLUMN currency VARCHAR(3) NULL,
    ADD COLUMN billed_on DATE NULL,
    ADD COLUMN next_billing_on DATE NULL,
    ADD COLUMN extracted_at TIMESTAMP NULL;

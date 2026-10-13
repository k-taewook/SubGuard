-- 기존 DB에 메일 종류(결제 완료/결제 예고/기타) 열 추가 (7주차 보완). 열만 추가하고 데이터는 바꾸지 않는다.
-- mail_type이 비어 있는 메일은 다음 "가져오기" 때 추출 결과가 새로 채워진다
USE subguard;

ALTER TABLE email_receipts
    ADD COLUMN mail_type VARCHAR(20) NULL;

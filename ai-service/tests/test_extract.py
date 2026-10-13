from datetime import date, datetime, timezone
from decimal import Decimal

import pytest
from fastapi.testclient import TestClient

from app.extraction import ner, rules
from app.extraction.extractor import extract
from app.extraction.text import to_plain
from app.main import app

NETFLIX = dict(
    sender="Netflix <info@account.netflix.com>",
    subject="[Netflix] 결제 영수증",
    body="<html><head><style>p{color:red}</style></head><body><p>안녕하세요, 넷플릭스 회원님.</p>"
         "<table><tr><td>결제 금액</td><td>17,000원</td></tr><tr><td>결제일</td><td>2026년 9월 15일</td></tr></table>"
         "<p>다음 결제일은 10월 15일입니다.</p></body></html>",
)
CHATGPT = dict(
    sender="OpenAI <noreply@tm.openai.com>",
    subject="Your ChatGPT Plus receipt",
    body="Receipt from OpenAI\nAmount paid $20.00\nDate paid Sep 21, 2026\nSubtotal $20.00\nTax $0.00\n"
         "Total $20.00\nNext billing date: October 21, 2026",
)
COUPANG = dict(
    sender="쿠팡 <no-reply@coupang.com>",
    subject="쿠팡 와우 멤버십 정기결제 안내",
    body="고객님의 와우 멤버십 월회비가 정기결제되었습니다.\n결제일시: 2026.09.10 00:11\n결제금액: 7,890원\n"
         "결제수단: 신한카드\n다음 결제 예정일: 2026.10.10",
)
RECEIVED = datetime(2026, 9, 15, 10, 0)


@pytest.fixture
def rules_only(monkeypatch):
    # NER 모델 없이 규칙 기반만으로도 결과가 나와야 한다
    monkeypatch.setattr(ner, "_pipeline", None)
    monkeypatch.setattr(ner, "_load_failed", True)


def test_html_body_becomes_plain_text_without_styles():
    text = to_plain(NETFLIX["body"])
    assert "color:red" not in text
    assert "결제 금액 17,000원" in text
    assert "<" not in text


def test_amounts_prefer_keyword_and_parse_currency():
    best = rules.best_amount(rules.find_amounts("적립 포인트 1,000원\n결제금액: 7,890원"))
    assert (best.value, best.currency) == (Decimal("7890"), "KRW")
    best = rules.best_amount(rules.find_amounts("Subtotal $1,234.56 Tax $10.00 Total $1,244.56"))
    assert (best.value, best.currency) == (Decimal("1244.56"), "USD")
    assert rules.best_amount(rules.find_amounts("₩9,900 결제")).value == Decimal("9900")


def test_dates_split_paid_and_next_billing_and_infer_year():
    dates = rules.find_dates("결제일 2026.12.28\n다음 결제일은 1월 28일입니다.", date(2026, 12, 28))
    assert rules.best_date(dates, "paid").value == date(2026, 12, 28)
    assert rules.best_date(dates, "next").value == date(2027, 1, 28)
    dates = rules.find_dates("Paid on 3 Sep 2026", date(2026, 9, 3))
    assert rules.best_date(dates, "paid").value == date(2026, 9, 3)


def test_korean_netflix_receipt(rules_only):
    r = extract(**NETFLIX, received_at=RECEIVED)
    assert (r.merchant, r.merchantSource) == ("Netflix", "subject")
    assert (r.amount, r.currency) == (Decimal("17000"), "KRW")
    assert (r.billedOn, r.billedOnSource) == (date(2026, 9, 15), "rule")
    assert r.nextBillingOn == date(2026, 10, 15)
    assert not r.nerAvailable


def test_english_chatgpt_receipt(rules_only):
    r = extract(**CHATGPT, received_at=RECEIVED)
    assert r.merchant == "OpenAI"
    assert (r.amount, r.currency) == (Decimal("20.00"), "USD")
    assert r.billedOn == date(2026, 9, 21)
    assert r.nextBillingOn == date(2026, 10, 21)


def test_coupang_receipt_and_entity_positions(rules_only):
    r = extract(**COUPANG, received_at=RECEIVED)
    assert r.merchant == "쿠팡"
    assert r.amount == Decimal("7890")
    assert r.billedOn == date(2026, 9, 10)
    assert r.nextBillingOn == date(2026, 10, 10)
    for e in r.entities:
        assert r.text[e.start:e.end] == e.text


def test_falls_back_to_received_date_when_no_date_in_mail(rules_only):
    r = extract("Spotify <no-reply@spotify.com>", "Spotify Premium 결제 영수증", "10,900원이 결제되었습니다.", RECEIVED)
    assert (r.billedOn, r.billedOnSource) == (date(2026, 9, 15), "received")
    assert r.merchant == "Spotify"


def test_payment_processor_uses_product_line_and_skips_date_brackets(rules_only):
    r = extract("Google Play <googleplay-noreply@google.com>", "Google Play 주문 영수증 (2026. 9. 5.)",
                "YouTube Premium (YouTube) 구독\n월 14,900원\n합계: ₩14,900/월\n결제 수단: 신한카드", RECEIVED)
    assert (r.merchant, r.merchantSource) == ("YouTube Premium", "body")
    assert r.amount == Decimal("14900")
    assert r.billedOn == date(2026, 9, 5)


def test_utc_received_time_is_converted_to_korean_date(rules_only):
    # 9월 14일 16시(UTC)는 한국 시간으로 9월 15일 01시
    r = extract("Spotify <no-reply@spotify.com>", "Spotify Premium 결제 영수증", "10,900원",
                datetime(2026, 9, 14, 16, 0, tzinfo=timezone.utc))
    assert r.billedOn == date(2026, 9, 15)


# Apple 영수증 구조를 흉내 낸 가짜 메일(주소·계정 등 개인정보 없음)
APPLE_TAIL = ("₩100의 부가가치세(VAT) 포함\n청구 및 지불\n홍길동\n대한민국\n샘플시 샘플로 1\n카카오페이 sa****@example.com\n"
              "{price}\n위의 요금제에 대한 지불을 확인하는 이메일입니다.\n"
              "전액을 환불 받으려면 월간 구독 업그레이드 후 15일 이내 또는 연간 결제 후 45일 이내에 Apple로 문의하십시오.\n"
              "구독 관리 ›\n구입 내역 ›")
APPLE_ICLOUD = "영수증\n2026년 9월 9일\n주문 ID:\nABCDEF1234\nApple 계정:\nsample@example.com\niCloud\n" \
               "50GB가 포함된 iCloud+(월간)\nApple Inc.\n2026년 10월 10일에 갱신 예정\n₩1,100\n" + APPLE_TAIL.format(price="₩1,100")
APPLE_KAKAO = "영수증\n2026년 9월 5일\n주문 ID:\nZZZZ9999\nApple 계정:\nsample@example.com\n카카오톡\n" \
              "톡클라우드 (월간)\nKakao Corp.\n2026년 10월 5일에 갱신 예정\n₩2,900\n" + APPLE_TAIL.format(price="₩2,900")


def test_apple_receipt_uses_item_above_price_not_refund_notice(rules_only):
    r = extract("Apple <no_reply@email.apple.com>", "Apple에서 발행한 영수증입니다.", APPLE_ICLOUD,
                datetime(2026, 9, 10, 5, 13))
    assert (r.merchant, r.merchantSource) == ("iCloud", "body")
    assert r.amount == Decimal("1100")
    assert r.billedOn == date(2026, 9, 9)
    # "2026년 10월 10일에 갱신 예정"처럼 날짜 뒤에 붙은 표시도 다음 결제일로 본다
    assert r.nextBillingOn == date(2026, 10, 10)
    assert r.mailType == "PAID"


def test_apple_receipt_for_third_party_app_joins_app_and_item(rules_only):
    r = extract("Apple <no_reply@email.apple.com>", "Apple에서 발행한 영수증입니다.", APPLE_KAKAO,
                datetime(2026, 9, 5, 9, 0))
    assert r.merchant == "카카오톡 톡클라우드"
    assert r.amount == Decimal("2900")
    assert r.nextBillingOn == date(2026, 10, 5)


PRICE_CHANGE = dict(
    sender="Google Play <googleplay-noreply@google.com>",
    subject="Google One 구독을 유지하기 위해서 예정된 가격 변경에 동의해주세요",
    body="Google One 정기 구독(Google AI Pro)을 활성 상태로 유지하려면 2026년 10월 2일에 요금이 ₩0에서 "
         "₩29000/개월(으)로 변경되는 데 동의하셔야 합니다.",
)


def test_price_change_notice_is_scheduled_not_paid(rules_only):
    r = extract(**PRICE_CHANGE, received_at=datetime(2026, 9, 3, 1, 52))
    assert r.mailType == "SCHEDULED"
    assert r.billedOn is None and r.billedOnSource is None
    assert r.nextBillingOn == date(2026, 10, 2)
    assert r.amount == Decimal("29000")
    assert r.merchant == "Google One"


def test_receipt_mentioning_next_payment_stays_paid(rules_only):
    for sample in (NETFLIX, COUPANG, CHATGPT):
        assert extract(**sample, received_at=RECEIVED).mailType == "PAID"


def test_english_upcoming_charge_without_receipt_words_is_scheduled(rules_only):
    r = extract("Spotify <no-reply@spotify.com>", "Your Premium plan",
                "Your plan will renew on Oct 2, 2026 and you will be charged $10.99.", RECEIVED)
    assert r.mailType == "SCHEDULED"
    assert r.billedOn is None
    assert r.nextBillingOn == date(2026, 10, 2)


def test_mail_without_amount_or_signal_is_other(rules_only):
    r = extract("Netflix <info@netflix.com>", "Netflix 구독을 시작해 주셔서 감사합니다", "이제 시청을 시작하세요.", RECEIVED)
    assert r.mailType == "OTHER"


def test_extract_endpoint(rules_only):
    res = TestClient(app).post("/extract", json={**NETFLIX, "receivedAt": "2026-09-15T10:00:00"})
    assert res.status_code == 200
    body = res.json()
    assert body["merchant"] == "Netflix"
    assert body["amount"] == 17000
    assert body["billedOn"] == "2026-09-15"
    assert body["nextBillingOn"] == "2026-10-15"
    assert any(e["label"] == "AMOUNT" for e in body["entities"])
    assert body["mailType"] == "PAID"


@pytest.mark.skipif(not ner.available(), reason="NER 모델을 불러올 수 없음(네트워크·설치 확인)")
def test_ner_model_finds_organization_in_korean_text():
    entities = ner.find_entities("쿠팡 와우 멤버십 월회비가 신한카드로 결제되었습니다.")
    assert any(e.label == "OG" for e in entities)

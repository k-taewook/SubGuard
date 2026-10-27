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
    # 발신자는 "쿠팡"(일반 쇼핑)이지만 제목에 구독 상품 "쿠팡 와우"가 있으므로 그쪽을 쓴다
    assert (r.merchant, r.merchantSource) == ("쿠팡 와우", "service")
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
    # 본문에 "Google One 정기 구독(Google AI Pro)"이 있으므로 더 구체적인 요금제 이름으로 잡힌다
    assert r.merchant == "Google AI Pro (Gemini)"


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


GOOGLE_ONE_CANCEL = dict(
    sender="Google Play <googleplay-noreply@google.com>",
    subject="Google One 정기 결제가 취소됩니다",
    body="Google Play Google Digital Inc.에서 Google Play를 통해 제공하는 Google One 구독이 2026. 10. 3.에 취소됩니다. "
         "주문 번호: SOP.0000-0000-0000-00000 주문 날짜: 2025. 10. 3. 오전 1시 52분 34초 GMT+9 Google Play 주문 내역을 확인하세요.",
)


def test_cancellation_mail_is_cancelled_with_end_date_and_service_from_subject(rules_only):
    r = extract(**GOOGLE_ONE_CANCEL, received_at=datetime(2026, 9, 23, 14, 6))
    assert r.mailType == "CANCELLED"
    assert (r.merchant, r.merchantSource) == ("Google One", "service")
    assert r.billedOn is None
    assert r.nextBillingOn == date(2026, 10, 3)  # 해지일


def test_google_one_mail_about_ai_pro_plan_is_named_ai_pro(rules_only):
    # 제목은 Google One이지만 본문에 Google AI Pro 요금제가 적힌 실제 메일 형식 → 체험 종료 메일과 같은 서비스로 묶이도록
    r = extract(GOOGLE_ONE_CANCEL["sender"], GOOGLE_ONE_CANCEL["subject"],
                "Google One 정기 구독(Google AI Pro (5 TB))이 2026. 10. 3.에 취소됩니다.", RECEIVED)
    assert r.merchant == "Google AI Pro (Gemini)"
    assert r.mailType == "CANCELLED"


def test_english_cancellation_uses_end_date(rules_only):
    r = extract("Spotify <no-reply@spotify.com>", "Your Premium subscription",
                "Your subscription has been cancelled. Premium ends on Nov 2, 2026.", RECEIVED)
    assert r.mailType == "CANCELLED"
    assert r.nextBillingOn == date(2026, 11, 2)


def test_how_to_cancel_sentence_in_receipt_is_not_cancellation(rules_only):
    # Apple 영수증의 "취소할 때까지 요금이 청구됩니다"는 해지 안내가 아니다
    r = extract("Apple <no_reply@email.apple.com>", "Apple에서 발행한 영수증입니다.", APPLE_ICLOUD, RECEIVED)
    assert r.mailType == "PAID"


def test_subscription_product_in_subject_beats_company_name_and_receipt_without_amount_is_paid(rules_only):
    r = extract("배달의민족 <no-reply@baemin.com>", "[배달의민족] 배민클럽 이용료 결제 안내",
                "매달 배민클럽 이용료가 결제되었습니다. 혜택을 확인해 보세요.", datetime(2026, 9, 12, 9, 0))
    assert (r.merchant, r.merchantSource) == ("배민클럽", "service")
    assert r.mailType == "PAID"
    assert r.amount is None
    assert (r.billedOn, r.billedOnSource) == (date(2026, 9, 12), "received")


def test_trial_ended_mail_is_cancelled_and_named_by_subject_product(rules_only):
    r = extract("Google One <googleone-noreply@google.com>", "Google AI Pro 체험판이 종료되었습니다",
                "Google AI Pro 체험판이 종료되었습니다. Pro의 Gemini, 기타 차세대 Google AI 기능, 5TB의 공유 가능한 스토리지를 "
                "사용하실 수 없습니다. Google AI Pro 요금제를 갱신하면 구독을 빠르게 복원할 수 있습니다.", RECEIVED)
    assert r.mailType == "CANCELLED"
    assert (r.merchant, r.merchantSource) == ("Google AI Pro (Gemini)", "service")
    assert r.billedOn is None


def test_trial_ending_soon_is_still_scheduled(rules_only):
    r = extract("Netflix <info@account.netflix.com>", "무료 체험 종료 안내",
                "무료 체험이 2026년 10월 3일에 종료됩니다. 이후 매달 17,000원이 결제됩니다.", RECEIVED)
    assert r.mailType == "SCHEDULED"


def test_refund_or_order_cancel_with_amount_is_not_a_payment(rules_only):
    r = extract("무신사 <no-reply@musinsa.com>", "주문 취소 안내", "주문 취소가 완료되었습니다. 환불 금액 89,000원", RECEIVED)
    assert r.mailType == "OTHER"


@pytest.mark.parametrize("subject, body", [
    ("ChatGPT Plus 플랜이 갱신되지 않았습니다", "결제 수단 문제로 ChatGPT Plus 플랜이 갱신되지 않았습니다."),
    ("Your ChatGPT Plus plan didn’t renew", "We couldn't renew your ChatGPT Plus subscription. Update your payment method."),
    ("Payment failed", "Your payment for ChatGPT Plus has failed."),
    ("결제 실패 안내", "ChatGPT Plus 결제에 실패했습니다."),
])
def test_renewal_failure_is_treated_as_subscription_end(rules_only, subject, body):
    r = extract("OpenAI <noreply@tm.openai.com>", subject, body, RECEIVED)
    assert r.mailType == "CANCELLED"
    assert r.billedOn is None


OPENAI_ANNOUNCEMENT = dict(
    sender="OpenAI <noreply@email.openai.com>",
    subject="GPT-5.6 is now more affordable and faster",
    body="Today, we're making GPT-5.6 more affordable and faster. GPT-5.6 Luna now costs 80% less.\n"
         "Read the announcement\nLuna now costs $0.20 per million input tokens and $1.20 per million output tokens.\n"
         "Try GPT-5.6 Luna\nView updated API pricing\nThank you for building with OpenAI",
)


def test_price_announcement_with_token_prices_is_not_a_payment(rules_only):
    r = extract(**OPENAI_ANNOUNCEMENT, received_at=RECEIVED)
    assert r.mailType == "OTHER"
    assert r.mailTypeEvidence.startswith("광고·공지")


def test_korean_ad_with_monthly_price_is_not_a_payment(rules_only):
    r = extract("넷플릭스 <info@mailer.netflix.com>", "(광고) 지금 가입하면 첫 달 50% 할인",
                "월 9,900원으로 넷플릭스를 시작하세요. 이벤트 기간: 2026.10.01 ~ 2026.10.31", RECEIVED)
    assert r.mailType == "OTHER"


def test_amount_without_payment_words_needs_payment_label(rules_only):
    # 결제를 확인하는 말은 없지만 "결제금액:" 표시가 붙은 금액 → 결제
    r = extract("웨이브 <help@wavve.com>", "10월 이용 내역", "이용권: 베이직\n결제금액: 7,900원", RECEIVED)
    assert r.mailType == "PAID"
    # 가격만 적힌 안내 → 기타
    r = extract("웨이브 <help@wavve.com>", "요금제 안내", "베이직 요금제는 월 7,900원입니다.", RECEIVED)
    assert r.mailType == "OTHER"


def test_receipt_with_discount_line_stays_paid(rules_only):
    # 영수증의 "할인 금액" 줄이나 혜택 안내가 있어도, 본문에 결제 확인이 있으면 결제
    r = extract("쿠팡 <no-reply@coupang.com>", "쿠팡 와우 멤버십 정기결제 안내",
                "월회비가 정기결제되었습니다.\n결제금액: 7,890원\n할인 금액: 0원\n와우 회원 할인 혜택을 누리세요.", RECEIVED)
    assert r.mailType == "PAID"


def test_receipt_subject_wins_over_promo_footer(rules_only):
    r = extract("Netflix <info@account.netflix.com>", "[Netflix] 결제 영수증",
                "결제 금액 17,000원\n친구에게 추천하고 할인 혜택을 받으세요.", RECEIVED)
    assert r.mailType == "PAID"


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


# 결제대행(카카오페이·네이버페이·토스페이·PAYCO) 영수증: 제목은 "[카카오페이] 결제가 완료되었어요."뿐이고 서비스명은 본문 항목에 있다(가짜 메일)
KAKAOPAY_TABLE = (
    "<html><body><table><tr><td>카카오페이 결제 내역</td></tr>"
    "<tr><td>구매처</td><td>Google</td></tr><tr><td>상품명</td><td>YouTube Premium</td></tr>"
    "<tr><td>결제일시</td><td>2026.10.15 12:34</td></tr><tr><td>결제금액</td><td>14,900원</td></tr>"
    "<tr><td>결제수단</td><td>카카오페이머니</td></tr></table></body></html>")
PAY_RECEIVED = datetime(2026, 10, 15, 4, 0, tzinfo=timezone.utc)


def test_kakaopay_receipt_uses_product_field_instead_of_processor_in_subject():
    r = extract("카카오페이 <noreply@kakaopay.com>", "[카카오페이] 결제가 완료되었어요.", KAKAOPAY_TABLE, PAY_RECEIVED)
    assert (r.merchant, r.merchantSource) == ("YouTube Premium", "field")
    assert (r.amount, r.billedOn, r.mailType) == (Decimal("14900"), date(2026, 10, 15), "PAID")


def test_field_value_on_next_line_is_read():
    body = "구매처\nGoogle\n상품명\nYouTube Premium\n결제 일시\n2026.10.15 12:34\n결제 금액\n14,900원"
    r = extract("카카오페이 <noreply@kakaopay.com>", "[카카오페이] 결제가 완료되었어요.", body, PAY_RECEIVED)
    assert r.merchant == "YouTube Premium"


@pytest.mark.parametrize("sender, subject, body, merchant", [
    # 사전에 없는 가게는 상품명(월 회원권)보다 가맹점명을 쓴다
    ("네이버페이 <naverpayadmin_noreply@navercorp.com>", "[네이버페이] 결제하신 내역을 안내해 드립니다.",
     "가맹점명 : 동네헬스장\n상품명 : 월 회원권\n결제일시 : 2026.10.05 09:00\n총 결제금액 : 50,000원", "동네헬스장"),
    # 사용처가 사전의 회사명이면 서비스명으로 바꾼다
    ("토스페이 <no-reply@toss.im>", "토스페이 결제 완료 안내",
     "사용처 넷플릭스서비시스코리아\n결제 금액 17,000원\n결제 일시 2026-10-03 00:05", "Netflix"),
    # "가맹점 정보" 같은 제목 줄은 건너뛰고, "외 1건"은 뺀다
    ("PAYCO <payco@nhn.com>", "[PAYCO] 결제 완료", "가맹점 정보\n상점명 (주)우아한형제들\n상품명 배민클럽 외 1건\n결제금액 3,990원",
     "배민클럽"),
])
def test_payment_processor_receipts_read_merchant_and_product_fields(sender, subject, body, merchant):
    assert extract(sender, subject, body, PAY_RECEIVED).merchant == merchant


def test_processor_receipt_without_fields_falls_back_to_processor_name():
    r = extract("카카오페이 <noreply@kakaopay.com>", "[카카오페이] 결제가 완료되었어요.", "결제금액 14,900원", PAY_RECEIVED)
    assert r.merchant == "카카오페이"


# 실제 카카오페이 영수증 형식: 항목마다 "- " 목록 기호가 붙고, 아래에 충전계좌(은행명)가 나온다(번호는 가짜)
KAKAOPAY_LIST = """결제가 완료되었어요.
결제정보
- 구매처 : Google
- 상품명 : Youtube Subscription
* 상세 항목은 '플레이스토어 > 계정 > 주문내역'에서 확인 가능합니다.
- 결제일시 : 2026. 10. 23. 14:28
- 결제금액 : 14,900원
- 결제수단 : 카카오페이머니
- 잔액충전 : 14,900원
- 충전계좌 : 농협***0000
- 가맹점 주문번호 : TEST-ORDER-0000
외국환거래법 제8조에 따라 해외 거래 내역을 금융감독원에 제공합니다.
최종결제금액 14,900원
해외결제 등록내역은 카카오페이 앱 > 설정 > 자동·정기결제 메뉴에서 확인해주세요."""


def test_kakaopay_fields_with_list_marks_are_read_instead_of_bank_name():
    r = extract("카카오페이 <no-reply@kakaopaycorp.net>", "[카카오페이] 결제가 완료되었어요.", KAKAOPAY_LIST, PAY_RECEIVED)
    assert (r.merchant, r.merchantSource) == ("YouTube Premium", "field")
    assert (r.amount, r.billedOn, r.mailType) == (Decimal("14900"), date(2026, 10, 23), "PAID")


# 디즈니+ 정기 결제 확인(자동 갱신 완료)과 멤버십 취소 메일(가짜 메일, 실제 형식을 따라 씀)
DISNEY = "Disney+ <disneyplus@trx.mail2.disneyplus.com>"
DISNEY_RENEWED = """멤버십 자동 갱신
스트리밍 서비스를 계속 이용하실 수 있습니다.
멤버십 갱신 확인:
멤버십
디즈니+ 스탠다드
요금 상세 내역
디즈니+ 스탠다드
매월 ₩9,900
(부가세 10% 포함)"""
DISNEY_CANCELLED = """디즈니+ 멤버십이 취소되었습니다
아쉽지만 작별 인사를 드립니다. 디즈니+에 대한 액세스가 2026년 10월 02일에 종료됩니다.
하지만 언제든지 멤버십 취소를 철회하고 멤버십을 재시작하실 수 있습니다."""


def test_renewal_confirmation_is_paid_not_scheduled():
    # 본문의 "자동 갱신"은 예고 신호지만, "정기 결제 확인"·"갱신 확인"은 이미 결제가 끝났다는 뜻이다
    r = extract(DISNEY, "디즈니+ 멤버십 정기 결제 확인", DISNEY_RENEWED, datetime(2026, 9, 2, 2, 12, tzinfo=timezone.utc))
    assert (r.mailType, r.merchant, r.amount) == ("PAID", "Disney+", Decimal("9900"))
    assert r.billedOn == date(2026, 9, 2)


def test_membership_cancelled_mail_without_keyword_in_subject():
    r = extract(DISNEY, "아쉽지만 작별 인사를 드립니다", DISNEY_CANCELLED, datetime(2026, 9, 29, 2, 21, tzinfo=timezone.utc))
    assert (r.mailType, r.merchant, r.nextBillingOn) == ("CANCELLED", "Disney+", date(2026, 10, 2))


def test_request_to_confirm_payment_is_not_paid():
    r = extract("Netflix <info@account.netflix.com>", "결제 정보 업데이트", "결제 확인이 필요합니다. 결제 수단을 업데이트해 주세요.",
                datetime(2026, 9, 2, tzinfo=timezone.utc))
    assert r.mailType != "PAID"


def _store_receipt(merchant, product):
    return (f"결제정보\n- 구매처 : {merchant}\n- 상품명 : {product}\n"
            "- 결제일시 : 2026. 10. 9. 18:06\n- 결제금액 : 2,900원\n- 가맹점 주문번호 : TEST-0000")


@pytest.mark.parametrize("merchant, product, expected", [
    # 앱마켓 공통 표기: 상품명 속 'Apple Music' 글자로 오인하지 않고 결제 창구 이름만 남긴다(어떤 앱인지는 backend가 찾음)
    ("Apple Services", "App Store & Apple Music: 10.09 구입 항목", "App Store"),
    ("Google", "Google Play 구매 항목", "Google Play"),
    # 상품명이 구체적이면 그 서비스
    ("Apple Services", "Apple Music 개인 멤버십", "Apple Music"),
    ("Google", "Youtube Subscription", "YouTube Premium"),
])
def test_app_store_receipts_via_kakaopay(merchant, product, expected):
    r = extract("카카오페이 <no-reply@kakaopaycorp.com>", "[카카오페이] 결제가 완료되었어요.",
                _store_receipt(merchant, product), PAY_RECEIVED)
    assert (r.merchant, r.amount, r.mailType) == (expected, Decimal("2900"), "PAID")


# 라프텔 휴면 계정 전환 안내(가짜 메일). "전환되면 … 멤버십이 해지됩니다"는 조건 문장이라 해지가 아니다
LAFTEL_DORMANT = """안녕하세요, 라프텔입니다.
회원님의 계정이 1년 이상 로그인 기록이 없어 2026년 10월 23일에 휴면 계정으로 전환될 예정입니다.
휴면 계정으로 전환되면 회원님의 개인정보는 별도로 분리 보관되며, 이용 중인 멤버십 및 자동결제가 해지됩니다."""


def test_dormant_account_notice_is_not_cancellation():
    r = extract("라프텔 <noreply@notice.laftel.net>", "[라프텔] 휴면 계정 전환 안내", LAFTEL_DORMANT,
                datetime(2026, 9, 23, 15, 35, tzinfo=timezone.utc))
    assert r.mailType == "OTHER"
    assert "휴면" in r.mailTypeEvidence


@pytest.mark.parametrize("body", [
    "결제 수단을 업데이트하지 않으면 멤버십이 해지됩니다.",
    "구독 해지 시 남은 기간은 환불되지 않으며, 정기결제가 종료됩니다.",
])
def test_conditional_cancellation_sentence_is_not_cancellation(body):
    r = extract("OO <noreply@oo.example>", "[OO] 이용 안내", body, datetime(2026, 9, 2, tzinfo=timezone.utc))
    assert r.mailType != "CANCELLED"


def test_actual_cancellation_after_conditional_sentence_is_still_found():
    body = "결제 수단을 업데이트하지 않으면 멤버십이 해지됩니다.\n요청에 따라 멤버십이 해지되었습니다."
    r = extract("OO <noreply@oo.example>", "[OO] 멤버십 안내", body, datetime(2026, 9, 2, tzinfo=timezone.utc))
    assert (r.mailType, r.mailTypeEvidence) == ("CANCELLED", "멤버십이 해지되었")

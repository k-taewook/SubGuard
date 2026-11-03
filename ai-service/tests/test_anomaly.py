from datetime import date
from decimal import Decimal

from fastapi.testclient import TestClient

from app.anomaly.detector import Cancellation, Payment, Subscription, detect
from app.main import app

TODAY = date(2026, 11, 3)
# 메일·CSV가 충분히 예전부터 있다(처음 보는 결제를 판단할 수 있음)
COVERAGE = {"GMAIL": date(2026, 1, 1), "NAVER": date(2026, 1, 1), "CSV": date(2026, 1, 1)}


def d(text):
    return date.fromisoformat(text)


def pay(day, amount, source="CSV", origin=None, currency="KRW"):
    return Payment(d(day), Decimal(amount) if amount is not None else None, currency, source,
                   origin or ("CSV" if source == "CSV" else "GMAIL"))


def sub(name="Netflix", payments=(), raw=None, known=True, category="영상", status="ACTIVE", cycle="MONTHLY", **kw):
    payments = list(payments)
    return Subscription(name, category, known, status, cycle, payments, list(raw) if raw is not None else payments, **kw)


def types(alerts):
    return [(a.name, a.type) for a in alerts]


def test_price_increase_against_usual_amount():
    s = sub(payments=[pay("2026-08-03", "13500"), pay("2026-09-03", "13500"), pay("2026-10-03", "17000")])
    [a] = detect([s], TODAY, COVERAGE)
    assert (a.type, a.severity, a.amount, a.previousAmount) == ("PRICE_INCREASE", "MEDIUM", Decimal("17000"),
                                                                 Decimal("13500"))
    assert "평소 13,500원 → 이번 결제 17,000원 (+3,500원, +25.9%)" == a.detail


def test_small_difference_or_old_change_is_not_alerted():
    small = sub(payments=[pay("2026-09-03", "17000"), pay("2026-10-03", "17200")])
    old = sub(payments=[pay("2026-06-03", "13500"), pay("2026-07-03", "17000")])
    assert detect([small, old], TODAY, COVERAGE) == []


def test_scheduled_price_change_from_notice_mail():
    s = sub("Google One", [pay("2026-10-02", "2400")], category="클라우드",
            scheduledAmount=Decimal("4400"), scheduledOn=d("2026-11-02"))
    alerts = detect([s], d("2026-10-20"), COVERAGE)
    assert ("Google One", "PRICE_CHANGE_SCHEDULED") in types(alerts)


def test_payment_after_cancellation():
    s = sub("Disney+", [pay("2026-09-02", "9900"), pay("2026-11-02", "9900")],
            cancellations=[Cancellation(d("2026-09-29"), d("2026-10-02"), False)])
    [a] = detect([s], TODAY, COVERAGE)
    assert (a.type, a.severity, a.date) == ("PAID_AFTER_CANCEL", "HIGH", d("2026-11-02"))


def test_trial_converted_to_paid_and_trial_ending_soon():
    converted = sub("Google AI Pro (Gemini)", [pay("2026-10-12", "29000", "EMAIL")], category="AI",
                    trialMails=[d("2026-09-12")])
    ending = sub("Midjourney", [], category="AI", trialMails=[d("2026-10-25")],
                 scheduledAmount=Decimal("14000"), scheduledOn=d("2026-11-08"))
    alerts = detect([converted, ending], TODAY, COVERAGE)
    assert sorted(types(alerts)) == [("Google AI Pro (Gemini)", "TRIAL_CONVERTED"), ("Midjourney", "TRIAL_ENDING")]


def test_trial_end_mail_then_payment_is_trial_converted_not_paid_after_cancel():
    s = sub("Google AI Pro (Gemini)", [pay("2026-10-12", "29000", "EMAIL")], category="AI",
            cancellations=[Cancellation(d("2026-10-03"), d("2026-10-03"), True)], trialMails=[d("2026-10-03")])
    assert types(detect([s], TODAY, COVERAGE)) == [("Google AI Pro (Gemini)", "TRIAL_CONVERTED")]


def test_duplicate_charge_in_card_statement():
    once = pay("2026-10-15", "14900")
    s = sub("YouTube Premium", [pay("2026-09-15", "14900"), once],
            raw=[pay("2026-09-15", "14900"), once, pay("2026-10-15", "14900")])
    [a] = [x for x in detect([s], TODAY, COVERAGE) if x.type == "DUPLICATE"]
    assert (a.severity, a.date) == ("HIGH", d("2026-10-15"))


def test_receipt_mail_and_card_row_of_same_payment_is_not_duplicate():
    raw = [pay("2026-10-15", "14900"), pay("2026-10-15", "14900", "EMAIL")]
    s = sub("YouTube Premium", [pay("2026-09-15", "14900"), pay("2026-10-15", "14900")],
            raw=[pay("2026-09-15", "14900")] + raw)
    assert all(a.type != "DUPLICATE" for a in detect([s], TODAY, COVERAGE))


def test_new_subscription_and_unknown_recurring_payment():
    new = sub("YouTube Premium", [pay("2026-10-15", "14900")])
    unknown = sub("동네헬스장", [pay("2026-09-05", "50000"), pay("2026-10-05", "50000")], known=False, category=None)
    store = sub("App Store", [pay("2026-09-09", "1100"), pay("2026-10-09", "1100")], known=False, category="앱마켓")
    alerts = detect([new, unknown, store], TODAY, COVERAGE)
    assert sorted(types(alerts)) == [("App Store", "NEW_RECURRING"), ("YouTube Premium", "NEW_SUBSCRIPTION"),
                                     ("동네헬스장", "NEW_RECURRING")]


def test_not_new_when_mailbox_starts_right_before_first_payment():
    # 메일함을 정리해 9월부터만 메일이 있으면, 9월 첫 결제가 새 구독인지 예전부터 쓰던 것인지 알 수 없다
    s = sub("YouTube Premium", [pay("2026-09-23", "14900", "EMAIL", "NAVER"), pay("2026-10-23", "14900", "EMAIL", "NAVER")])
    assert detect([s], TODAY, {"NAVER": d("2026-09-07")}) == []
    # 메일이 8월 초부터 있었다면 9/23 첫 결제는 새 구독이다
    assert types(detect([s], TODAY, {"NAVER": d("2026-08-01")})) == [("YouTube Premium", "NEW_SUBSCRIPTION")]


def test_store_payments_of_different_apps_are_not_price_change_or_duplicate():
    s = sub("App Store", [pay("2026-10-09", "1100"), pay("2026-10-09", "2900")],
            raw=[pay("2026-10-09", "1100"), pay("2026-10-09", "2900")], known=False, category="앱마켓")
    assert all(a.type not in ("PRICE_INCREASE", "DUPLICATE") for a in detect([s], TODAY, {}))


def test_anomalies_endpoint_sorts_high_severity_first():
    body = {"today": "2026-11-03", "coverage": {"CSV": "2026-01-01"}, "subscriptions": [
        {"name": "Netflix", "category": "영상", "known": True, "cycle": "MONTHLY",
         "payments": [{"date": "2026-09-03", "amount": 13500, "currency": "KRW", "source": "CSV", "origin": "CSV"},
                      {"date": "2026-10-03", "amount": 17000, "currency": "KRW", "source": "CSV", "origin": "CSV"}]},
        {"name": "Disney+", "category": "영상", "known": True, "status": "ACTIVE",
         "payments": [{"date": "2026-11-02", "amount": 9900, "currency": "KRW", "source": "CSV", "origin": "CSV"},
                      {"date": "2026-09-02", "amount": 9900, "currency": "KRW", "source": "CSV", "origin": "CSV"}],
         "cancellations": [{"received": "2026-09-29", "endsOn": "2026-10-02"}]},
    ]}
    res = TestClient(app).post("/anomalies", json=body)
    assert res.status_code == 200
    alerts = res.json()["alerts"]
    assert [(a["name"], a["type"]) for a in alerts] == [("Disney+", "PAID_AFTER_CANCEL"), ("Netflix", "PRICE_INCREASE")]
    assert alerts[1]["previousAmount"] == 13500

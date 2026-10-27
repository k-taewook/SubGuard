from datetime import date

from fastapi.testclient import TestClient

from app.main import app
from app.periodicity.detector import add_months, detect


def d(text):
    return date.fromisoformat(text)


def days(*texts):
    return [d(t) for t in texts]


def test_monthly_payments_on_same_day():
    p = detect("Netflix", days("2026-07-03", "2026-08-03", "2026-09-03"))
    assert p.cycle == "MONTHLY"
    assert (p.intervals, p.matched, p.regularity) == (2, 2, 1.0)
    assert p.intervalDays == 31
    assert p.nextOn == d("2026-10-03")


def test_monthly_tolerates_february_and_app_store_renewing_a_day_early():
    assert detect("KT", days("2026-01-25", "2026-02-25", "2026-03-25")).cycle == "MONTHLY"
    p = detect("iCloud", days("2026-07-10", "2026-08-09", "2026-09-10", "2026-10-09"))
    assert p.cycle == "MONTHLY"
    assert p.nextOn == d("2026-11-09")


def test_missing_receipt_month_still_counts_as_monthly():
    # 8월 영수증이 빠져 7/12 → 9/12 간격이 62일
    p = detect("배민클럽", days("2026-06-12", "2026-07-12", "2026-09-12", "2026-10-12"))
    assert p.cycle == "MONTHLY"
    assert p.matched == 3


def test_weekly_quarterly_and_yearly():
    assert detect("주간", days("2026-09-01", "2026-09-08", "2026-09-15", "2026-09-22")).cycle == "WEEKLY"
    assert detect("분기", days("2026-01-15", "2026-04-15", "2026-07-15")).cycle == "QUARTERLY"
    p = detect("연간", days("2025-03-02", "2026-03-02"))
    assert p.cycle == "YEARLY"
    assert p.nextOn == d("2027-03-02")


def test_irregular_purchases_are_not_periodic():
    p = detect("스타벅스", days("2026-09-01", "2026-09-03", "2026-09-17", "2026-09-18", "2026-10-09"))
    assert p.cycle is None
    assert p.nextOn is None


def test_single_payment_has_no_interval():
    p = detect("Netflix", days("2026-09-03"))
    assert (p.cycle, p.intervals, p.intervalDays) == (None, 0, None)


def test_same_day_duplicates_are_counted_once():
    p = detect("Netflix", days("2026-08-03", "2026-08-03", "2026-09-03"))
    assert p.intervals == 1
    assert p.cycle == "MONTHLY"


def test_add_months_clamps_to_month_end():
    assert add_months(d("2026-01-31"), 1) == d("2026-02-28")
    assert add_months(d("2026-11-30"), 3) == d("2027-02-28")


def test_periodicity_endpoint_keeps_input_order():
    res = TestClient(app).post("/periodicity", json={"series": [
        {"key": "Netflix", "dates": ["2026-08-03", "2026-09-03"]},
        {"key": "스타벅스", "dates": ["2026-09-01"]},
    ]})
    assert res.status_code == 200
    body = res.json()["results"]
    assert [r["key"] for r in body] == ["Netflix", "스타벅스"]
    assert body[0]["cycle"] == "MONTHLY"
    assert body[0]["nextOn"] == "2026-10-03"
    assert body[1]["cycle"] is None

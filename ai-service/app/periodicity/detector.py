# 결제 날짜 시계열의 결제 간격을 분석해 정기결제 주기(매주·매월·분기·매년)를 판별하고 다음 결제일을 예측한다
import calendar
from dataclasses import dataclass
from datetime import date, timedelta
from statistics import median

# 주기별로 같은 주기로 볼 결제 간격(일) 범위. 매월은 2월(28일)·31일 달과 하루 이르거나 늦은 갱신까지 허용한다
CYCLES = [("WEEKLY", 5, 9), ("MONTHLY", 26, 35), ("QUARTERLY", 80, 100), ("YEARLY", 350, 380)]
# 결제 간격 중 이 비율 이상이 주기에 맞아야 정기결제로 본다
MIN_REGULARITY = 0.75
# 영수증 한 통이 빠져 간격이 주기의 2배가 된 경우도 주기에 맞는 것으로 센다
MAX_SKIPPED = 2
STEP_MONTHS = {"MONTHLY": 1, "QUARTERLY": 3, "YEARLY": 12}


@dataclass
class Periodicity:
    key: str
    cycle: str | None  # None이면 결제가 한 번뿐이거나 간격이 일정하지 않음
    intervalDays: float | None  # 결제 간격의 중앙값
    intervals: int  # 결제 간격 수(결제 횟수 - 1)
    matched: int  # 주기에 맞는 간격 수
    regularity: float  # matched / intervals
    nextOn: date | None  # 마지막 결제일 + 한 주기


def add_months(d: date, months: int) -> date:
    """말일을 넘기면 그 달의 마지막 날로 맞춘다(1/31 + 1개월 = 2/28)."""
    month = d.month - 1 + months
    year, month = d.year + month // 12, month % 12 + 1
    return date(year, month, min(d.day, calendar.monthrange(year, month)[1]))


def next_billing(last: date, cycle: str) -> date:
    if cycle == "WEEKLY":
        return last + timedelta(days=7)
    return add_months(last, STEP_MONTHS[cycle])


def _fits(gap: int, low: int, high: int) -> bool:
    return any(low * k <= gap <= high * k for k in range(1, MAX_SKIPPED + 1))


def detect(key: str, dates: list[date]) -> Periodicity:
    days = sorted(set(dates))
    gaps = [(b - a).days for a, b in zip(days, days[1:])]
    if not gaps:
        return Periodicity(key, None, None, 0, 0, 0.0, None)
    mid = float(median(gaps))
    for cycle, low, high in CYCLES:
        if low <= mid <= high:
            matched = sum(_fits(g, low, high) for g in gaps)
            regularity = round(matched / len(gaps), 2)
            if regularity >= MIN_REGULARITY:
                return Periodicity(key, cycle, mid, len(gaps), matched, regularity, next_billing(days[-1], cycle))
            return Periodicity(key, None, mid, len(gaps), matched, regularity, None)
    return Periodicity(key, None, mid, len(gaps), 0, 0.0, None)

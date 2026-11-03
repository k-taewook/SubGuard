# 구독마다 평소 결제(금액·날짜)와 비교해 이상결제를 찾는다: 가격 변동, 해지 후 결제, 무료 체험 후 유료 전환, 중복 결제, 처음 보는 정기결제
from dataclasses import dataclass, field
from datetime import date, timedelta
from decimal import Decimal
from statistics import median

# 이 기간 안에 일어난 일만 알린다(오래된 일은 이미 알고 있다고 본다)
RECENT_DAYS = 60
# 사전에 있는 구독의 첫 결제가 이 기간 안이면 새 구독, 사전에 없는 이름은 두 번째 결제로 주기가 확인되므로 조금 더 길게 본다
NEW_KNOWN_DAYS = 45
NEW_UNKNOWN_DAYS = 75
# 그 출처(메일함·CSV)의 데이터가 첫 결제보다 이만큼 앞서 있어야 '처음 결제'라고 말할 수 있다(메일함을 정리했으면 판단하지 않음)
OBSERVED_BEFORE_DAYS = 35
# 무료 체험 안내 뒤 이 기간 안의 첫 결제를 체험 후 유료 전환으로 본다
TRIAL_DAYS = 45
# 가격 변동으로 볼 최소 차이: 평소 금액의 5% 이상이면서 원화 100원·외화 0.5 이상
PRICE_RATE = Decimal("0.05")
STORE_CATEGORY = "앱마켓"
SEVERITY_ORDER = {"HIGH": 0, "MEDIUM": 1, "LOW": 2}
CYCLE_LABEL = {"WEEKLY": "매주", "MONTHLY": "매월", "QUARTERLY": "3개월마다", "YEARLY": "매년"}


@dataclass
class Payment:
    date: date
    amount: Decimal | None
    currency: str | None
    source: str  # EMAIL / CSV
    origin: str  # GMAIL / NAVER / CSV


@dataclass
class Cancellation:
    received: date
    endsOn: date
    trial: bool


@dataclass
class Subscription:
    name: str
    category: str | None
    known: bool  # 구독 서비스 사전에 있는 서비스
    status: str  # ACTIVE / CANCELLING / CANCELLED
    cycle: str | None
    payments: list[Payment]  # 같은 결제는 한 번으로 센 결제
    rawPayments: list[Payment]  # 합치기 전 결제(중복 결제 판단용)
    cancellations: list[Cancellation] = field(default_factory=list)
    trialMails: list[date] = field(default_factory=list)
    scheduledAmount: Decimal | None = None
    scheduledOn: date | None = None


@dataclass
class Alert:
    name: str
    type: str  # PRICE_INCREASE / PRICE_DECREASE / PRICE_CHANGE_SCHEDULED / PAID_AFTER_CANCEL / TRIAL_CONVERTED / TRIAL_ENDING / DUPLICATE / NEW_SUBSCRIPTION / NEW_RECURRING
    severity: str  # HIGH / MEDIUM / LOW
    date: date
    title: str
    detail: str
    amount: Decimal | None = None
    previousAmount: Decimal | None = None
    currency: str | None = None


def money(amount: Decimal | None, currency: str | None) -> str:
    if amount is None:
        return "금액 미확인"
    if currency in (None, "KRW"):
        return f"{int(amount.quantize(Decimal('1'))):,}원"
    if currency == "USD":
        return f"${amount:,.2f}"
    return f"{currency} {amount:,.2f}"


def _min_diff(currency: str | None) -> Decimal:
    return Decimal("100") if currency in (None, "KRW") else Decimal("0.5")


def _price_alerts(sub: Subscription, today: date) -> list[Alert]:
    alerts: list[Alert] = []
    if sub.category == STORE_CATEGORY:
        return alerts  # 앱마켓 묶음에는 여러 앱의 결제가 섞여 금액 비교가 의미 없다
    known = sorted((p for p in sub.payments if p.amount is not None), key=lambda p: p.date)
    latest = known[-1] if known else None
    if latest is not None:
        same = [p for p in known if p.currency == latest.currency]
        # 평소 금액: 마지막 결제 전 최근 세 번의 중앙값(한 번 튄 금액에 흔들리지 않도록)
        previous = [p.amount for p in same[:-1][-3:]]
        if previous and latest.date >= today - timedelta(days=RECENT_DAYS):
            base = Decimal(median(previous))
            diff = latest.amount - base
            if base > 0 and abs(diff) >= max(base * PRICE_RATE, _min_diff(latest.currency)):
                up = diff > 0
                rate = diff / base * 100
                alerts.append(Alert(
                    sub.name, "PRICE_INCREASE" if up else "PRICE_DECREASE", "MEDIUM" if up else "LOW", latest.date,
                    "가격 인상" if up else "가격 인하",
                    f"평소 {money(base, latest.currency)} → 이번 결제 {money(latest.amount, latest.currency)} "
                    f"({'+' if up else '−'}{money(abs(diff), latest.currency)}, {rate:+.1f}%)",
                    latest.amount, base, latest.currency))
    # 결제 예고 메일의 예정 금액이 지금 금액과 다르면 미리 알린다(가격 변경 안내)
    if sub.scheduledAmount is not None and sub.scheduledOn is not None and sub.scheduledOn >= today and latest:
        diff = sub.scheduledAmount - latest.amount
        if abs(diff) >= max(latest.amount * PRICE_RATE, _min_diff(latest.currency)):
            alerts.append(Alert(
                sub.name, "PRICE_CHANGE_SCHEDULED", "MEDIUM", sub.scheduledOn, "가격 변경 예정",
                f"{sub.scheduledOn}부터 {money(latest.amount, latest.currency)} → "
                f"{money(sub.scheduledAmount, latest.currency)}",
                sub.scheduledAmount, latest.amount, latest.currency))
    return alerts


def _cancel_alerts(sub: Subscription, today: date) -> list[Alert]:
    alerts: list[Alert] = []
    for c in sub.cancellations:
        # 해지 메일을 받은 뒤이고 이용 종료일 이후의 결제(해지했는데 다시 결제됨)
        after = sorted((p for p in sub.payments if p.date > c.received and p.date >= c.endsOn), key=lambda p: p.date)
        if not after or after[0].date < today - timedelta(days=RECENT_DAYS):
            continue
        p = after[0]
        if c.trial:
            alerts.append(Alert(
                sub.name, "TRIAL_CONVERTED", "MEDIUM", p.date, "무료 체험 후 유료 전환",
                f"{c.received} 무료 체험 종료 안내 뒤 {p.date}에 첫 결제 {money(p.amount, p.currency)}",
                p.amount, None, p.currency))
        else:
            alerts.append(Alert(
                sub.name, "PAID_AFTER_CANCEL", "HIGH", p.date, "해지 후 결제",
                f"{c.endsOn}에 해지(이용 종료)됐는데 {p.date}에 {money(p.amount, p.currency)}이 결제됨. "
                "다시 구독한 것이 아니라면 결제 내역을 확인하세요",
                p.amount, None, p.currency))
    return alerts


def _trial_alerts(sub: Subscription, today: date) -> list[Alert]:
    alerts: list[Alert] = []
    for t in sub.trialMails:
        if any(p.date < t for p in sub.payments):
            continue  # 체험 안내 전에 이미 결제하던 구독
        after = sorted((p for p in sub.payments if t <= p.date <= t + timedelta(days=TRIAL_DAYS)), key=lambda p: p.date)
        if after:
            p = after[0]
            if p.date >= today - timedelta(days=RECENT_DAYS):
                alerts.append(Alert(
                    sub.name, "TRIAL_CONVERTED", "MEDIUM", p.date, "무료 체험 후 유료 전환",
                    f"{t} 무료 체험 안내 뒤 {p.date}에 첫 결제 {money(p.amount, p.currency)}",
                    p.amount, None, p.currency))
        elif sub.scheduledOn is not None and sub.scheduledOn >= today and sub.status == "ACTIVE":
            # 아직 결제 전: 체험이 끝나면 결제될 예정
            alerts.append(Alert(
                sub.name, "TRIAL_ENDING", "MEDIUM", sub.scheduledOn, "무료 체험 종료 후 결제 예정",
                f"{sub.scheduledOn}에 {money(sub.scheduledAmount, None)} 결제 예정. 계속 쓰지 않을 거면 그 전에 해지하세요",
                sub.scheduledAmount, None, None))
            break
    return alerts


def _duplicate_alerts(sub: Subscription, today: date) -> list[Alert]:
    # 카드·계좌 거래내역(CSV)에서 같은 금액이 이틀 안에 두 번 나온 경우. 메일은 같은 영수증이 Gmail API·IMAP으로
    # 두 번 들어올 수 있어 보지 않고, 앱마켓은 여러 앱이 같은 금액으로 결제될 수 있어 보지 않는다
    if sub.category == STORE_CATEGORY:
        return []
    rows = sorted((p for p in sub.rawPayments if p.source == "CSV" and p.amount is not None), key=lambda p: p.date)
    alerts: list[Alert] = []
    for a, b in zip(rows, rows[1:]):
        if a.amount == b.amount and (b.date - a.date).days <= 1 and b.date >= today - timedelta(days=RECENT_DAYS):
            when = f"{a.date}" if a.date == b.date else f"{a.date}·{b.date}"
            alerts.append(Alert(
                sub.name, "DUPLICATE", "HIGH", b.date, "중복 결제 의심",
                f"{when}에 {money(b.amount, b.currency)}이 두 번 결제됨(거래내역 2건). 한 번만 결제해야 했다면 환불을 요청하세요",
                b.amount, None, b.currency))
    return alerts


def _new_alerts(sub: Subscription, today: date, coverage: dict[str, date]) -> list[Alert]:
    if sub.status == "CANCELLED" or not sub.payments:
        return []
    ordered = sorted(sub.payments, key=lambda p: p.date)
    first, last = ordered[0], ordered[-1]
    since = coverage.get(first.origin)
    if since is None or since > first.date - timedelta(days=OBSERVED_BEFORE_DAYS):
        return []  # 그 출처의 데이터가 첫 결제 직전부터만 있어 예전부터 쓰던 구독인지 알 수 없다
    cycle = CYCLE_LABEL.get(sub.cycle or "", "")
    if sub.known and sub.category != STORE_CATEGORY:
        if first.date >= today - timedelta(days=NEW_KNOWN_DAYS):
            return [Alert(sub.name, "NEW_SUBSCRIPTION", "LOW", first.date, "새 구독 시작",
                          f"{first.date}에 첫 결제 {money(first.amount, first.currency)}"
                          + (f" · {cycle} 결제" if cycle else ""), first.amount, None, first.currency)]
        return []
    if first.date >= today - timedelta(days=NEW_UNKNOWN_DAYS) and len(ordered) <= 3:
        what = ("App Store·Google Play 결제라 어떤 앱인지 확인이 필요합니다" if sub.category == STORE_CATEGORY
                else "모르는 결제라면 어떤 서비스인지 확인하세요")
        return [Alert(sub.name, "NEW_RECURRING", "MEDIUM", last.date, "처음 보는 정기결제",
                      f"{first.date}부터 {len(ordered)}번 결제" + (f"({cycle})" if cycle else "")
                      + f" · {money(last.amount, last.currency)}. {what}", last.amount, None, last.currency)]
    return []


def detect(subscriptions: list[Subscription], today: date, coverage: dict[str, date]) -> list[Alert]:
    alerts: list[Alert] = []
    for sub in subscriptions:
        found = (_price_alerts(sub, today) + _cancel_alerts(sub, today) + _trial_alerts(sub, today)
                 + _duplicate_alerts(sub, today) + _new_alerts(sub, today, coverage))
        # 같은 결제를 두 규칙이 알리면(체험 종료 메일 + 체험 안내) 하나만 남기고,
        # 체험 후 유료 전환으로 알린 첫 결제는 '새 구독 시작'으로 다시 알리지 않는다
        converted = {a.date for a in found if a.type == "TRIAL_CONVERTED"}
        seen: set[tuple[str, date]] = set()
        for a in found:
            if (a.type, a.date) in seen or (a.type == "NEW_SUBSCRIPTION" and a.date in converted):
                continue
            seen.add((a.type, a.date))
            alerts.append(a)
    return sorted(alerts, key=lambda a: (SEVERITY_ORDER[a.severity], -a.date.toordinal(), a.name))

# 정규식으로 금액·날짜를 찾고, 주변 키워드(결제금액·합계·결제일 등)로 어떤 값이 진짜 결제 정보인지 점수를 매긴다
import re
from dataclasses import dataclass
from datetime import date, timedelta
from decimal import Decimal, InvalidOperation

_NUM_KRW = r"\d{1,3}(?:,\d{3})+|\d+"
_NUM_USD = r"\d{1,3}(?:,\d{3})+(?:\.\d{1,2})?|\d+(?:\.\d{1,2})?"

_AMOUNT_PATTERNS = [
    (re.compile(rf"(?:₩|￦|KRW)\s?({_NUM_KRW})"), "KRW"),
    (re.compile(rf"({_NUM_KRW})\s?원(?![가-힣])"), "KRW"),
    (re.compile(rf"(?:US\$|\$|USD)\s?({_NUM_USD})"), "USD"),
    (re.compile(rf"({_NUM_USD})\s?USD"), "USD"),
]
_AMOUNT_GOOD = re.compile(
    r"(결제\s?금액|총\s?결제|결제하신\s?금액|청구\s?금액|이용\s?금액|승인\s?금액|합계|총액|총\s?금액|결제\s?예정\s?금액|"
    r"total|amount\s?paid|amount\s?charged|amount|charged|price)",
    re.IGNORECASE)
_AMOUNT_BAD = re.compile(r"(할인|적립|포인트|부가세|vat|tax|subtotal|소계|환불)", re.IGNORECASE)

_MONTHS = {m: i + 1 for i, m in enumerate(
    ["jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec"])}
_DATE_PATTERNS = [
    (re.compile(r"(\d{4})\s*년\s*(\d{1,2})\s*월\s*(\d{1,2})\s*일"), "ymd"),
    (re.compile(r"(\d{4})\s?[.\-/]\s?(\d{1,2})\s?[.\-/]\s?(\d{1,2})"), "ymd"),
    (re.compile(r"\b(jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec)[a-z]*\.?\s+(\d{1,2}),?\s+(\d{4})", re.IGNORECASE), "mdy"),
    (re.compile(r"\b(\d{1,2})\s+(jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec)[a-z]*\.?,?\s+(\d{4})", re.IGNORECASE), "dmy"),
    # 연도 없이 "10월 15일"만 있는 경우는 메일 수신일 기준으로 연도를 정한다
    (re.compile(r"(?<!\d)(?<!년\s)(\d{1,2})\s*월\s*(\d{1,2})\s*일"), "md"),
]
_DATE_PAID = re.compile(
    r"(결제\s?일시?|결제\s?일자|승인\s?일시?|거래\s?일시?|이용\s?일시?|청구\s?일|주문\s?일시?|"
    r"date\s?paid|payment\s?date|paid\s?on|billed\s?on|invoice\s?date|order\s?date|date)",
    re.IGNORECASE)
_DATE_NEXT = re.compile(
    r"(다음\s?결제|다음\s?청구|갱신\s?예정|갱신일|만료일|next\s?(billing|payment|charge)|renews?\s?on|renewal\s?date)",
    re.IGNORECASE)

# "2026년 10월 10일에 갱신 예정"처럼 날짜 뒤에 붙는 다음 결제 표시
_DATE_NEXT_AFTER = re.compile(r"^\s*(에|부터)?\s*(자동\s?)?(갱신|결제|청구)\s?(예정|됩니다|될\s?예정)", re.IGNORECASE)

_CONTEXT = 30


@dataclass
class AmountMatch:
    value: Decimal
    currency: str
    start: int
    end: int
    score: float


@dataclass
class DateMatch:
    value: date
    kind: str  # "paid" 또는 "next"
    start: int
    end: int
    score: float


def _before(text: str, start: int) -> str:
    return text[max(0, start - _CONTEXT):start]


def find_amounts(text: str) -> list[AmountMatch]:
    found: list[AmountMatch] = []
    taken: list[tuple[int, int]] = []
    for pattern, currency in _AMOUNT_PATTERNS:
        for m in pattern.finditer(text):
            if any(s < m.end() and m.start() < e for s, e in taken):
                continue
            try:
                value = Decimal(m.group(1).replace(",", ""))
            except InvalidOperation:
                continue
            context = _before(text, m.start())
            score = 0.0
            if _AMOUNT_GOOD.search(context):
                score += 3
            if _AMOUNT_BAD.search(text[max(0, m.start() - 12):m.start()]):
                score -= 2
            if value == 0:
                score -= 1
            taken.append((m.start(), m.end()))
            found.append(AmountMatch(value, currency, m.start(), m.end(), score))
    return sorted(found, key=lambda a: a.start)


def best_amount(amounts: list[AmountMatch]) -> AmountMatch | None:
    if not amounts:
        return None
    # 점수가 같으면 더 큰 금액(보통 합계)을 고른다
    return max(amounts, key=lambda a: (a.score, a.value))


def _make_date(year: int, month: int, day: int) -> date | None:
    try:
        return date(year, month, day)
    except ValueError:
        return None


def find_dates(text: str, reference: date) -> list[DateMatch]:
    found: list[DateMatch] = []
    taken: list[tuple[int, int]] = []
    for pattern, order in _DATE_PATTERNS:
        for m in pattern.finditer(text):
            if any(s < m.end() and m.start() < e for s, e in taken):
                continue
            g = m.groups()
            context = _before(text, m.start())
            after = text[m.end():m.end() + 15]
            kind = "next" if _DATE_NEXT.search(context) or _DATE_NEXT_AFTER.search(after) else "paid"
            if order == "ymd":
                value = _make_date(int(g[0]), int(g[1]), int(g[2]))
            elif order == "mdy":
                value = _make_date(int(g[2]), _MONTHS[g[0][:3].lower()], int(g[1]))
            elif order == "dmy":
                value = _make_date(int(g[2]), _MONTHS[g[1][:3].lower()], int(g[0]))
            else:
                value = _make_date(reference.year, int(g[0]), int(g[1]))
                if value is not None:
                    # 다음 결제일이 기준일보다 앞서면 내년, 결제일이 기준일보다 한참 뒤면 작년으로 본다
                    if kind == "next" and value < reference:
                        value = _make_date(reference.year + 1, value.month, value.day)
                    elif kind == "paid" and value > reference + timedelta(days=1):
                        value = _make_date(reference.year - 1, value.month, value.day)
            if value is None:
                continue
            score = 0.0
            if kind == "next" or _DATE_PAID.search(context):
                score += 3
            taken.append((m.start(), m.end()))
            found.append(DateMatch(value, kind, m.start(), m.end(), score))
    return sorted(found, key=lambda d: d.start)


def best_date(dates: list[DateMatch], kind: str) -> DateMatch | None:
    candidates = [d for d in dates if d.kind == kind]
    if not candidates:
        return None
    # 점수가 같으면 먼저 나온 날짜를 고른다
    return max(candidates, key=lambda d: (d.score, -d.start))


# 메일 종류: 이미 끝난 결제(PAID)인지, 앞으로의 결제를 알리는 예고(SCHEDULED)인지 구분한다
_PAID_SIGNALS = re.compile(
    r"(결제가?\s?완료|결제\s?되었|결제됐|승인\s?(되었|완료)|청구\s?되었|영수증|결제\s?내역|구매해\s?주셔서|"
    r"receipt|payment\s?(received|successful|confirmed)|thanks?\s?(you\s?)?for\s?your\s?(payment|purchase|order)|"
    r"you('ve|\s?have)\s?been\s?charged|amount\s?paid|order\s?confirmation)",
    re.IGNORECASE)
# 이 신호가 있으면 완료 신호가 함께 있어도 예고로 본다
_SCHEDULED_STRONG = re.compile(
    r"((가격|요금|금액|구독료)[^\n]{0,30}(변경|인상|조정)|변경\s?예정|동의(하셔야|해\s?주세요|해\s?주십시오)|"
    r"무료\s?체험[^\n]{0,15}(종료|끝)|price\s?(change|increase)|upcoming\s?(payment|charge|renewal|bill)|"
    r"(trial|free\s?period)\s?(ends|will\s?end|is\s?ending))",
    re.IGNORECASE)
# 영수증에도 "다음 결제 예정일"처럼 자주 나오므로 완료 신호가 없을 때만 예고로 본다
_SCHEDULED_WEAK = re.compile(
    r"((결제|청구|갱신)\s?예정|예정된|자동\s?갱신|will\s?be\s?(charged|billed)|will\s?(automatically\s?)?renew|renews\s?on)",
    re.IGNORECASE)


def classify(text: str, has_amount: bool) -> tuple[str, str | None]:
    strong = _SCHEDULED_STRONG.search(text)
    if strong:
        return "SCHEDULED", strong.group(0)
    paid = _PAID_SIGNALS.search(text)
    if paid:
        return "PAID", paid.group(0)
    weak = _SCHEDULED_WEAK.search(text)
    if weak:
        return "SCHEDULED", weak.group(0)
    return ("PAID", None) if has_amount else ("OTHER", None)

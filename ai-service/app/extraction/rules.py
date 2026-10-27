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
# "2026. 10. 3.에 취소됩니다", "해지일: 2026-10-03"처럼 해지·종료 날짜
_DATE_CANCEL_AFTER = re.compile(r"^\.?\s*(에|부터|자로)?\s*(취소|해지|종료|만료)", re.IGNORECASE)
_DATE_CANCEL_BEFORE = re.compile(
    r"(취소\s?일|해지\s?일|종료\s?일|만료\s?일|ends?\s?on|cancel+ed\s?on|expires?\s?on|access\s?until)", re.IGNORECASE)
_DATE_NEXT_AFTER = re.compile(r"^\.?\s*(에|부터)?\s*(자동\s?)?(갱신|결제|청구)\s?(예정|됩니다|될\s?예정)", re.IGNORECASE)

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
            if _DATE_CANCEL_AFTER.search(after) or _DATE_CANCEL_BEFORE.search(context[-15:]):
                kind = "cancel"
            elif _DATE_NEXT.search(context) or _DATE_NEXT_AFTER.search(after):
                kind = "next"
            else:
                kind = "paid"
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
                    if kind in ("next", "cancel") and value < reference:
                        value = _make_date(reference.year + 1, value.month, value.day)
                    elif kind == "paid" and value > reference + timedelta(days=1):
                        value = _make_date(reference.year - 1, value.month, value.day)
            if value is None:
                continue
            score = 0.0
            if kind in ("next", "cancel") or _DATE_PAID.search(context):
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
# "정기 결제 확인", "멤버십 갱신 확인", "갱신되었습니다"처럼 자동 갱신(결제)이 끝났다고 알리는 말도 결제 완료로 본다.
# "결제 확인이 필요합니다"처럼 확인을 요청하는 말은 빼고, 본문의 "자동 갱신"(예고 신호)보다 먼저 본다
_PAID_SIGNALS = re.compile(
    r"(결제가?\s?완료|결제\s?되었|결제됐|승인\s?(되었|완료)|청구\s?되었|영수증|결제\s?내역|구매해\s?주셔서|"
    r"결제\s?확인(?!\s?(이|을|를)?\s?(필요|부탁|해\s?주))|(갱신|연장)\s?(확인|완료)|(갱신|연장)\s?(되었|됐)|"
    r"receipt|payment\s?(received|successful|confirmed)|thanks?\s?(you\s?)?for\s?your\s?(payment|purchase|order)|"
    r"you('ve|\s?have)\s?been\s?charged|amount\s?paid|order\s?confirmation|"
    r"renewal\s?(confirmation|confirmed|successful)|(has\s?been|was)\s?(successfully\s?)?renewed)",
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


# 구독 해지·체험 종료 안내. "취소할 때까지 요금이 청구됩니다"처럼 해지 방법을 설명하는 문장은 잡지 않도록 '되었다/됩니다/완료'까지 본다.
# 체험은 "종료되었습니다"(이미 끝남)만 해지로 보고, "종료됩니다"(곧 끝나고 결제 시작)는 아래 결제 예고로 둔다
_CANCELLED = re.compile(
    r"((구독|정기\s?결제|멤버십|요금제|이용권|자동\s?갱신)[^\n]{0,20}(취소|해지|종료)\s?(되었|됐|됩니다|될\s?예정|완료|처리)|"
    r"(체험판|체험\s?기간|무료\s?체험|체험)[^\n]{0,10}(종료|만료)\s?(되었|됐|됨)|"
    r"(free\s?)?trial\s?(has\s?)?(ended|expired)|"
    # 갱신 실패·결제 실패: 구독이 이어지지 못한 상태로 본다(나중에 다시 결제되면 구독 목록에서 이용 중으로 돌아감)
    r"(갱신|자동\s?결제|결제)(이|가|에)?\s?(되지\s?않았|안\s?되었|실패)|"
    r"(did\s?n['’]?t|did\s?not|could\s?n['’]?t|could\s?not|unable\s?to|failed\s?to)\s?renew|"
    r"(was|has)\s?not\s?(been\s?)?renewed|payment\s?(has\s?)?(failed|declined|was\s?declined)|card\s?(was\s?)?declined|"
    r"해지\s?(가\s?)?완료|subscription\s?(has\s?been\s?|was\s?|is\s?)?(cancel+ed|ended|terminated)|"
    r"cancel+ation\s?(confirmed|confirmation)|you('ve|\s?have)\s?cancel+ed)",
    re.IGNORECASE)


# 주문 취소·환불 완료 메일. 금액이 적혀 있어도 결제가 아니다("환불 받으려면" 같은 안내 문장은 제외)
_REFUND = re.compile(
    r"((환불|결제\s?취소|주문\s?취소|구매\s?취소)\s?(이|가)?\s?(완료|되었|됐|처리)|"
    r"refund\s?(has\s?been\s?|was\s?)?(issued|processed|completed)|order\s?(has\s?been\s?|was\s?)?cancel+ed)",
    re.IGNORECASE)


# 광고·공지 신호. 가격이 적혀 있어도("$0.20 per million tokens", "월 9,900원으로 시작") 결제가 아니다
_PROMO = re.compile(
    r"((\d+\s?%|최대|특별|첫\s?달|첫\s?결제)\s?할인|할인\s?(이벤트|쿠폰|혜택|코드|가\s?적용)|쿠폰|이벤트|프로모션|특가|혜택\s?(을|를)?\s?(받|드리|누리)|지금\s?(바로\s?)?(가입|시작|구매|신청)|"
    r"\d+\s?%\s?(할인|저렴|off|less|cheaper)|announcement|introducing|now\s(costs|available)|"
    r"per\s(million|thousand|1k|1m)|per\s(input|output)?\s?tokens?|try\s(it|now|for\sfree)|"
    r"learn\s?more|read\sthe|sale\b|discount|promo(tion)?\b|newsletter|limited\s?time|special\s?offer)",
    re.IGNORECASE)


_AD_TAG = re.compile(r"(\(광고\)|\[광고\]|\(AD\)|\[AD\])", re.IGNORECASE)

# 계정·개인정보 안내(휴면 전환, 개인정보 이용내역, 로그인·비밀번호). 결제도 해지도 아니다.
# 휴면 안내에는 "휴면 계정으로 전환되면 … 멤버십이 해지됩니다" 같은 문장이 있어도 실제로 해지된 것이 아니다
_ACCOUNT_NOTICE = re.compile(
    r"(휴면|장기\s?미\s?(사용|이용|접속)|dormant|inactive\s?account|개인정보\s?(이용|처리)\s?(내역|방침)|"
    r"로그인\s?(알림|시도)|비밀번호|인증\s?번호|verification\s?code|password)",
    re.IGNORECASE)
# "전환되면", "업데이트하지 않으면", "해지 시", "~할 경우", "if"처럼 조건을 다는 말. 같은 문장 안에서 해지 문구 앞에 있으면
# 앞으로 그럴 수 있다는 안내일 뿐 해지된 것이 아니다
_CONDITION = re.compile(r"(되면|하면|않으면|않으실|않을|경우|\s시[\s,]|if\s|unless\s|otherwise)", re.IGNORECASE)
_SENTENCE_END = re.compile(r"[.!?\n]")


def _actual(pattern: re.Pattern, text: str) -> re.Match | None:
    """조건을 단 문장 속 문구는 건너뛰고, 실제로 일어난 일을 말하는 첫 문구를 찾는다."""
    for m in pattern.finditer(text):
        ends = list(_SENTENCE_END.finditer(text, 0, m.start()))
        sentence_start = ends[-1].end() if ends else 0
        if not _CONDITION.search(text[sentence_start:m.start()]):
            return m
    return None


def classify(subject: str, text: str, best_amount: AmountMatch | None) -> tuple[str, str | None]:
    """메일 종류와 근거 문구. 금액만 있다고 결제로 보지 않고, 결제를 확인하는 말이 있어야 결제 완료로 본다."""
    account = _ACCOUNT_NOTICE.search(subject)
    if account and not _PAID_SIGNALS.search(subject):
        return "OTHER", "계정·개인정보 안내: " + account.group(0)
    cancelled = _actual(_CANCELLED, text)
    if cancelled:
        return "CANCELLED", cancelled.group(0)
    refund = _REFUND.search(text)
    if refund:
        return "OTHER", refund.group(0)
    # 제목에 결제 신호가 있으면("[Netflix] 결제 영수증") 본문에 광고 문구가 섞여 있어도 영수증으로 본다
    paid_in_subject = _PAID_SIGNALS.search(subject)
    if paid_in_subject:
        return "PAID", paid_in_subject.group(0)
    # 제목의 (광고) 표시는 법으로 정해진 광고 메일 표시라 가장 확실한 광고 신호
    ad_tag = _AD_TAG.search(subject)
    if ad_tag:
        return "OTHER", "광고·공지: " + ad_tag.group(0)
    # "결제되었습니다·영수증" 같은 분명한 결제 확인과 가격 변경 안내는 광고 문구("할인 혜택")가 섞여 있어도 우선한다
    paid = _PAID_SIGNALS.search(text)
    if paid:
        return "PAID", paid.group(0)
    strong = _SCHEDULED_STRONG.search(text)
    if strong:
        return "SCHEDULED", strong.group(0)
    promo = _PROMO.search(text)
    if promo:
        return "OTHER", "광고·공지: " + promo.group(0)
    weak = _SCHEDULED_WEAK.search(text)
    if weak:
        return "SCHEDULED", weak.group(0)
    # 결제 신호가 없으면 "결제금액:", "합계", "Total"처럼 금액 바로 앞에 결제 표시가 있을 때만 결제로 본다
    if best_amount is not None and best_amount.score >= 3:
        return "PAID", text[max(0, best_amount.start - 12):best_amount.end].strip()
    return "OTHER", None

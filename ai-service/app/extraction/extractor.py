# 규칙 기반 결과와 NER 결과를 합쳐 메일 한 통에서 가맹점명·금액·결제일·다음 결제일을 고른다
import re
from dataclasses import dataclass, field
from datetime import date, datetime, timedelta, timezone
from decimal import Decimal

from . import ner, rules
from .text import to_plain
from ..normalize.normalizer import match_dictionary, to_key

# Windows에는 시간대 DB가 없어 ZoneInfo 대신 고정 오프셋을 쓴다
_KST = timezone(timedelta(hours=9))

# 발신자 이름이 이런 말이면 가게 이름으로 보기 어렵다
_GENERIC_SENDER = re.compile(
    r"^(no[-_ ]?reply|do[-_ ]?not[-_ ]?reply|notifications?|notice|alert|support|billing|receipts?|info|"
    r"고객\s?센터|알림|안내|관리자)$",
    re.IGNORECASE)
# 결제를 대신 처리하는 곳(실제 서비스명은 제목·본문에 있는 경우가 많다)
_PAYMENT_PROCESSORS = re.compile(
    r"(google\s?(play|payments)|apple|app\s?store|itunes|paypal|stripe|네이버\s?페이|naver\s?pay|카카오\s?페이|"
    r"kakao\s?pay|토스|toss|페이코|payco|스마일\s?페이|smile\s?pay|ssg\s?pay|l\.?\s?pay|엘\s?페이|페이북|"
    r"삼성\s?페이|samsung\s?pay|카드|은행|bank|card)",
    re.IGNORECASE)
# 결제대행 영수증 본문의 항목 이름. "구매처 Google", "상품명: YouTube Premium"처럼 같은 줄에 값이 오거나
# HTML 표가 풀리면서 값이 다음 줄로 내려온다
_FIELD_MERCHANT = r"(구매\s?처|가맹점\s?명?|판매\s?처|판매자|사용\s?처|결제\s?처|상점\s?명?|업체\s?명|merchant|store|seller)"
_FIELD_PRODUCT = (r"(상품\s?명|상품\s?정보|주문\s?상품|구매\s?상품|결제\s?상품|서비스\s?명|이용\s?서비스|품목|"
                  r"item|product|description)")
# "YouTube Premium 외 1건"의 뒷부분은 뺀다. "가맹점 정보", "가맹점 번호 123"처럼 항목 이름 뒤가 값이 아닌 줄은 건너뛴다
_FIELD_VALUE_END = re.compile(r"\s+외\s?\d+\s?(건|개)$")
_FIELD_NOISE = re.compile(r"^(정보|안내|내역|상세|문의|확인|번호|주문|주소|연락처|전화|사업자|대표)")
# 앱마켓이 대신 결제한 영수증의 공통 상품 표기("App Store & Apple Music: 10.09 구입 항목", "Google Play 구매 항목").
# 어떤 앱의 결제인지 적혀 있지 않으므로 서비스명으로 쓰지 않는다(상품명 속 'Apple Music' 글자로 오인하지 않도록)
STORE_CATEGORY = "앱마켓"
_STORE_GENERIC = re.compile(
    r"((구입|구매)\s?항목|purchased?\s?items?|^(app\s?store|google\s?play|itunes)(\s?&\s?apple\s?music)?\s*$)",
    re.IGNORECASE)
# "- 구매처 : Google"처럼 항목 앞에 붙은 목록 기호
_LIST_MARK = re.compile(r"^[-*•·▶▷■□○●◦※]+\s*")
_SUBJECT_BRACKET = re.compile(r"[\[【<(]\s*([^\]】>)]{2,30}?)\s*[\]】>)]")
_BRACKET_NOISE = re.compile(r"(광고|공지|안내|알림|영수증|결제|receipt|ad)$", re.IGNORECASE)
# 결제대행 영수증 본문의 "YouTube Premium (YouTube) 구독" 같은 상품 줄
_PRODUCT_LINE = re.compile(
    r"^\s*([A-Za-z0-9가-힣][^\n()]{1,40}?)\s*(?:\([^)]*\))?\s*(구독|멤버십|이용권|subscription|membership)",
    re.IGNORECASE | re.MULTILINE)
# "전액을 환불 받으려면 월간 구독…"처럼 안내 문장은 상품명이 아니다
_SENTENCE = re.compile(
    r"(려면|하려|하여|하십시오|합니다|습니다|입니다|에서|으로|경우|이내|후\s|까지|있는|하는|if\s|to\s|please)",
    re.IGNORECASE)
# 금액 바로 위에서 상품명을 찾을 때 건너뛰는 줄(세금·날짜·라벨·회사명 등)
_ITEM_SKIP = re.compile(
    r"(부가가치세|vat|tax|세금|갱신|예정|청구|지불|결제|주문|문서|영수증|합계|소계|total|subtotal|계정|"
    r"\b(inc|corp|co|ltd|llc|pte)\b\.?|주식회사|\(주\))",
    re.IGNORECASE)
_DATE_LIKE = re.compile(r"\d{4}\s*[년.\-/]|\d{1,2}\s*월\s*\d{1,2}\s*일|\b\d{1,2},?\s+\d{4}\b")
_MONEY = re.compile(r"[₩￦$]|\d[\d,]*\s?원|\b(KRW|USD)\b", re.IGNORECASE)
# 상품명 끝의 이용 기간·구독 표시와 괄호("(월간)", " 구독", " (YouTube)")는 뺀다
_NAME_SUFFIX = re.compile(
    r"(\s*\([^)]*\)|\s+(구독|멤버십|이용권|subscription|membership))+\s*$", re.IGNORECASE)
_HAS_LETTER = re.compile(r"[A-Za-z가-힣]")
_NER_MERCHANT_LABELS = {"OG", "AF"}
# 상위 서비스 이름으로 잡혔지만 본문에 더 구체적인 요금제가 적혀 있으면 그쪽으로 바꾼다
# ("Google One 정기 구독(Google AI Pro (5 TB))" → Google AI Pro)
_REFINEMENTS = {"Google One": {"Google AI Pro (Gemini)"}}
_NER_NOISE = re.compile(r"^(결제|영수증|고객|회원|서비스|멤버십|구독|주문|카드|은행)$")


@dataclass
class Entity:
    text: str
    label: str
    start: int
    end: int
    source: str  # "ner" 또는 "rule"


@dataclass
class Extraction:
    merchant: str | None = None
    merchantSource: str | None = None
    amount: Decimal | None = None
    currency: str | None = None
    billedOn: date | None = None
    billedOnSource: str | None = None
    nextBillingOn: date | None = None
    # PAID(결제 완료) / SCHEDULED(결제 예고) / CANCELLED(구독 해지) / OTHER. 해지 메일은 nextBillingOn에 해지일을 담는다
    mailType: str = "OTHER"
    mailTypeEvidence: str | None = None
    text: str = ""
    entities: list[Entity] = field(default_factory=list)
    nerAvailable: bool = False


def _sender_name(sender: str | None) -> tuple[str | None, str | None]:
    if not sender:
        return None, None
    m = re.match(r'^\s*"?([^"<]*?)"?\s*<([^>]+)>\s*$', sender)
    if m:
        return (m.group(1).strip() or None), m.group(2).strip()
    return None, sender.strip()


def _domain_name(address: str | None) -> str | None:
    if not address or "@" not in address:
        return None
    parts = address.split("@", 1)[1].lower().split(".")
    # account.netflix.com → netflix
    core = parts[-2] if len(parts) >= 2 else parts[0]
    return core.capitalize() if core else None


def _item_above_amount(text: str, amount_start: int) -> str | None:
    # App Store·Google Play 영수증은 "앱 이름 → 상품명 → 회사명 → 갱신 예정 → 금액" 순서라
    # 금액 줄부터 위로 올라가며 상품명처럼 보이는 줄을 최대 두 개(앱 이름, 상품명) 모은다
    lines = text[max(0, amount_start - 300):amount_start].splitlines()
    names: list[str] = []
    for i, line in enumerate(reversed(lines)):
        line = line.strip()
        if i == 0 and not line:
            continue
        if not line or "@" in line or ":" in line or not _HAS_LETTER.search(line):
            if names:
                break
            continue
        if (_ITEM_SKIP.search(line) or _DATE_LIKE.search(line) or _MONEY.search(line)
                or _PAYMENT_PROCESSORS.fullmatch(line)):
            if names:
                break
            continue
        if len(line) > 40 or _SENTENCE.search(line):
            break
        names.append(line)
        if len(names) == 2:
            break
    if not names:
        return None
    app = _NAME_SUFFIX.sub("", names[-1]) or names[-1]
    item = _NAME_SUFFIX.sub("", names[0]) or names[0]
    # 상품명에 앱 이름이 들어 있으면("iCloud" / "50GB가 포함된 iCloud+") 앱 이름만, 아니면 둘을 붙인다
    if len(names) == 1 or app.lower() in item.lower():
        return app
    return f"{app} {item}"


def _field(body_text: str, label: str) -> str | None:
    """결제대행 영수증 본문에서 항목 값을 찾는다. 줄 맨 앞의 항목 이름만 보고(안내 문장 속 낱말은 무시), 값이 없으면 다음 줄을 쓴다."""
    lines = body_text.splitlines()
    pattern = re.compile(rf"^{label}(?![A-Za-z])\s*[:：]?\s*(.*)$", re.IGNORECASE)
    for i, line in enumerate(lines):
        m = pattern.match(_LIST_MARK.sub("", line.strip()))
        if not m:
            continue
        value = m.group(2).strip() or (_LIST_MARK.sub("", lines[i + 1].strip()) if i + 1 < len(lines) else "")
        value = _FIELD_VALUE_END.sub("", value).strip(" :：")
        if (not value or len(value) > 60 or not _HAS_LETTER.search(value) or _FIELD_NOISE.match(value)
                or _MONEY.search(value) or _DATE_LIKE.search(value) or _SENTENCE.search(value)):
            continue
        return value
    return None


def _store_name(merchant: str | None, product: str | None) -> str | None:
    """구매처가 앱마켓(Apple Services, Google Play)이거나 상품명이 앱마켓 공통 표기면 앱마켓 이름(App Store / Google Play)."""
    if merchant:
        service = match_dictionary(to_key(merchant))
        if service and service.category == STORE_CATEGORY:
            return service.name
    if product and _STORE_GENERIC.search(product):
        hint = f"{merchant or ''} {product}".lower()
        return "Google Play" if "google" in hint else "App Store"
    return None


def _field_candidates(body_text: str) -> list[tuple[float, str, str]]:
    """구매처·상품명 항목. 상품명이 사전의 서비스면 가장 믿을 만하고(구매처 Google / 상품명 YouTube Premium),
    그다음이 사전에 있는 구매처, 사전에 없으면 구매처를 상품명보다 먼저 쓴다(동네헬스장 / 월회원권)."""
    candidates: list[tuple[float, str, str]] = []
    product = _field(body_text, _FIELD_PRODUCT)
    merchant = _field(body_text, _FIELD_MERCHANT)
    store = _store_name(merchant, product)
    if store:
        # 앱마켓 대리 결제: 상품명이 구체적이면(Youtube Subscription) 그 서비스, 공통 표기면 앱마켓 이름.
        # 어떤 앱의 결제인지는 backend가 같은 금액·주기의 구독을 찾아 묶는다
        service = match_dictionary(to_key(product)) if product and not _STORE_GENERIC.search(product) else None
        if service and service.category != STORE_CATEGORY:
            candidates.append((3.8, service.name, "field"))
        candidates.append((3.75, store, "field"))
        return candidates
    if merchant and _PAYMENT_PROCESSORS.fullmatch(merchant):
        merchant = None
    if product:
        service = match_dictionary(to_key(product))
        if service:
            candidates.append((3.8, service.name, "field"))
    if merchant:
        service = match_dictionary(to_key(merchant))
        candidates.append((3.7, service.name, "field") if service else (3.4, merchant, "field"))
    if product:
        candidates.append((3.1, _NAME_SUFFIX.sub("", product) or product, "field"))
    return candidates


def _merchant_candidates(sender: str | None, subject: str, body_text: str, ner_entities: list[Entity],
                         subject_len: int, amount_start: int | None, text: str) -> list[tuple[float, str, str]]:
    candidates: list[tuple[float, str, str]] = []
    processor_bracket = False
    for m in _SUBJECT_BRACKET.finditer(subject):
        name = m.group(1).strip()
        # "(2026. 9. 5.)"처럼 글자가 없는 괄호는 날짜·번호라 건너뛴다
        if _HAS_LETTER.search(name) and not _BRACKET_NOISE.search(name):
            # "[카카오페이] 결제가 완료되었어요."처럼 괄호가 결제대행이면 실제 서비스명은 본문에 있다
            if _PAYMENT_PROCESSORS.search(name):
                processor_bracket = True
                candidates.append((1.0, name, "subject"))
            else:
                candidates.append((4.0, name, "subject"))

    name, address = _sender_name(sender)
    processor = processor_bracket or bool(name and _PAYMENT_PROCESSORS.search(name))
    if name and not _GENERIC_SENDER.match(name):
        candidates.append((1.0 if processor else 3.0, name, "sender"))
    if processor or not name or _GENERIC_SENDER.match(name):
        candidates += _field_candidates(body_text)
        # 결제대행 메일 제목에 알려진 서비스명이 있으면 그것을 쓴다("Google One 정기 결제가 취소됩니다" → Google One)
        service = match_dictionary(to_key(subject))
        # "Google Play 주문 영수증"의 Google Play는 결제 창구일 뿐이라 서비스명으로 쓰지 않는다(본문의 상품 줄을 따름)
        if service and service.category != STORE_CATEGORY:
            candidates.append((3.6, service.name, "service"))
        # 결제대행·알림 계정이 보낸 메일은 본문의 상품 줄이 실제 서비스명인 경우가 많다
        item = _item_above_amount(text, amount_start) if amount_start is not None else None
        if item:
            candidates.append((3.3, item, "body"))
        for m in _PRODUCT_LINE.finditer(body_text):
            phrase = m.group(1).strip()
            if re.search(r"(고객|회원)님", phrase) or _SENTENCE.search(phrase):
                continue
            # "Google One 정기 구독"처럼 구독 앞의 '정기·월간' 같은 말은 서비스명이 아니다
            product = re.sub(r"(\s*(정기|월간|연간|월|연))+$", "", phrase)
            if product:
                candidates.append((3.2, product, "body"))
                break

    for e in ner_entities:
        if e.label not in _NER_MERCHANT_LABELS or _NER_NOISE.match(e.text) or len(e.text) < 2:
            continue
        if _PAYMENT_PROCESSORS.search(e.text):
            continue
        # 제목에서 찾은 기관명은 본문보다 믿을 만하다
        candidates.append((3.5 if e.start < subject_len else 2.0, e.text, "ner"))

    domain = _domain_name(address)
    if domain:
        candidates.append((0.5, domain, "sender"))
    return candidates


def extract(sender: str | None, subject: str | None, body: str | None,
            received_at: datetime | None = None) -> Extraction:
    subject = (subject or "").strip()
    body_text = to_plain(body)
    # 제목과 본문을 한 덩어리로 다뤄야 화면에서 같은 위치 정보로 하이라이트할 수 있다
    text = f"{subject}\n\n{body_text}" if body_text else subject
    subject_len = len(subject)
    # backend는 수신 시각을 UTC로 보내므로 한국 날짜로 바꿔서 쓴다
    if received_at is not None and received_at.tzinfo is not None:
        received_at = received_at.astimezone(_KST)
    reference = (received_at or datetime.now(_KST)).date()

    result = Extraction(text=text, nerAvailable=ner.available())

    ner_entities = [Entity(e.text, e.label, e.start, e.end, "ner") for e in ner.find_entities(text)]
    amounts = rules.find_amounts(text)
    dates = rules.find_dates(text, reference)
    rule_entities = [Entity(text[a.start:a.end], "AMOUNT", a.start, a.end, "rule") for a in amounts]
    rule_entities += [Entity(text[d.start:d.end], "DATE", d.start, d.end, "rule") for d in dates]

    # 규칙으로 찾은 금액·날짜와 겹치는 NER 개체는 화면에서 중복되지 않게 뺀다
    def overlaps(e: Entity) -> bool:
        return any(r.start < e.end and e.start < r.end for r in rule_entities)

    result.entities = sorted(rule_entities + [e for e in ner_entities if not overlaps(e)], key=lambda e: e.start)

    amount = rules.best_amount(amounts)
    candidates = _merchant_candidates(sender, subject, body_text, ner_entities, subject_len,
                                      amount.start if amount else None, text)
    if candidates:
        # 점수가 같으면 먼저 넣은 후보(제목 괄호 → 발신자 → NER 순)를 쓴다
        best = max(enumerate(candidates), key=lambda ic: (ic[1][0], -ic[0]))[1]
        result.merchant, result.merchantSource = best[1][:255], best[2]
        # 제목에 구독 상품명이 있고 고른 이름과 다른 서비스면 제목을 따른다. 메일이 무엇에 관한 것인지는 제목이 가장 정확하다
        # (배달의민족 → 배민클럽, 쿠팡 → 쿠팡 와우, Google One → Google AI Pro). 본문은 광고·혜택 안내가 섞여 있어 보지 않는다
        chosen = match_dictionary(to_key(result.merchant))
        product = match_dictionary(to_key(subject), subscription_only=True)
        if product and (chosen is None or chosen.name != product.name):
            result.merchant, result.merchantSource = product.name, "service"
        detail = match_dictionary(to_key(body_text[:600]), subscription_only=True)
        if detail and detail.name in _REFINEMENTS.get(result.merchant, set()):
            result.merchant, result.merchantSource = detail.name, "service"

    if amount:
        result.amount, result.currency = amount.value, amount.currency

    result.mailType, result.mailTypeEvidence = rules.classify(subject, text, amount)
    paid = rules.best_date(dates, "paid")
    next_billing = rules.best_date(dates, "next")
    if result.mailType == "CANCELLED":
        # 해지 메일은 결제가 아니므로 결제일을 비우고, 해지(종료)일을 nextBillingOn에 담는다
        cancel = rules.best_date(dates, "cancel") or next_billing
        result.nextBillingOn = cancel.value if cancel else None
        return result
    if result.mailType == "SCHEDULED":
        # 예고 메일은 아직 결제가 없으므로 결제일을 비우고, 메일 속 날짜를 예정일로 쓴다(금액은 예정 금액)
        scheduled = next_billing or paid
        result.nextBillingOn = scheduled.value if scheduled else None
        return result

    if paid:
        result.billedOn, result.billedOnSource = paid.value, "rule"
    elif received_at:
        result.billedOn, result.billedOnSource = received_at.date(), "received"
    if next_billing:
        result.nextBillingOn = next_billing.value
    return result

# 가맹점명 정규화: 잡음 제거 → 별칭 사전으로 대표 이름 찾기 → 사전에 없는 이름은 문자열 유사도로 묶기(클러스터링)
import re
import unicodedata
from dataclasses import dataclass
from difflib import SequenceMatcher

from .aliases import SERVICES, Service

# "NAVERPAY*넷플릭스", "PAYPAL *SPOTIFY", "GOOGLE*YOUTUBE"처럼 결제대행 이름이 앞에 붙은 경우 그 뒤가 실제 가맹점
_PROCESSOR_PREFIX = re.compile(
    r"^\s*(naver\s?pay|네이버\s?페이|kakao\s?pay|카카오\s?페이|payco|페이코|toss\s?pay|토스\s?페이|토스|kcp|kicc|"
    r"nice\s?pay|nicepay|inicis|이니시스|ksnet|danal|다날|paypal|google|stripe|pg)\s*[*\-_:/.]+\s*",
    re.IGNORECASE)
# 회사 형태·도메인·국가 표기
_LEGAL = re.compile(
    r"(\(주\)|㈜|주식회사|\(유\)|유한회사|\b(inc|corp|corporation|co|ltd|llc|limited|gmbh)\b\.?|"
    r"\.(com|co\.kr|kr|net|io)\b|\b(korea)\b|코리아)",
    re.IGNORECASE)
# 이름 뒤에 붙는 결제 관련 말
_NOISE_WORDS = re.compile(
    r"(정기\s?결제|자동\s?결제|결제|월\s?회비|이용료|요금|구독료|구독|멤버십|\(월간\)|\(연간\)|"
    r"\b(subscr|subscription|subscriptions|bill|billing|payment|monthly|annual|renewal)\b)",
    re.IGNORECASE)
_HANGUL = re.compile(r"[가-힣]")
_LATIN = re.compile(r"[a-z]")
_SIMILARITY = 0.85


@dataclass
class NormalizedName:
    raw: str
    normalized: str
    category: str | None
    subscription: bool
    method: str  # dictionary(사전) / similarity(유사도로 묶음) / cleaned(잡음 제거만)


def clean(raw: str) -> str:
    text = unicodedata.normalize("NFKC", raw or "").strip()
    text = _PROCESSOR_PREFIX.sub("", text)
    text = text.replace("*", " ")
    text = _LEGAL.sub(" ", text)
    text = _NOISE_WORDS.sub(" ", text)
    text = re.sub(r"[\s,_\-/|]+", " ", text).strip(" .·:")
    # 다 지워져 버리면 원래 이름을 쓴다
    return text or (raw or "").strip()


def to_key(text: str) -> str:
    # 비교용 키: 소문자, 한글·영문·숫자·+만 남김
    return re.sub(r"[^0-9a-z가-힣+]", "", unicodedata.normalize("NFKC", text).lower())


def _alias_matches(key: str, alias_key: str) -> bool:
    if key == alias_key:
        return True
    # 충분히 긴 별칭은 포함 관계로 찾는다("netflixcom" ⊃ "netflix", "넷플릭스코리아" ⊃ "넷플릭스")
    if (_HANGUL.search(alias_key) and len(alias_key) >= 3) or len(alias_key) >= 4:
        return alias_key in key
    # 두 글자 한글("벅스")은 앞에 올 때만 — "스타벅스" 안의 "벅스"를 Bugs로 보지 않기 위해
    if _HANGUL.search(alias_key):
        return key.startswith(alias_key)
    # "kt", "skt" 같은 짧은 영문 별칭은 앞에 오고 바로 뒤가 영문이 아닐 때만("ktx"는 제외)
    return key.startswith(alias_key) and not _LATIN.match(key[len(alias_key):len(alias_key) + 1])


def match_dictionary(key: str, subscription_only: bool = False) -> Service | None:
    best: tuple[Service, int] | None = None
    for service in SERVICES:
        if subscription_only and not service.subscription:
            continue
        for alias in service.aliases:
            alias_key = to_key(alias)
            if alias_key and _alias_matches(key, alias_key):
                # 여러 개가 맞으면 가장 긴 별칭("유튜브프리미엄" > "유튜브", "쿠팡와우" > "쿠팡")
                if best is None or len(alias_key) > best[1]:
                    best = (service, len(alias_key))
    return best[0] if best else None


def _jamo(text: str) -> str:
    # 한글 음절을 초성·중성·종성으로 풀어 "스타벅스"/"스타벅쓰" 같은 차이를 작게 본다
    out = []
    for ch in text:
        code = ord(ch) - 0xAC00
        if 0 <= code < 11172:
            out.append(chr(0x1100 + code // 588))
            out.append(chr(0x1161 + (code % 588) // 28))
            if code % 28:
                out.append(chr(0x11A7 + code % 28))
        else:
            out.append(ch)
    return "".join(out)


def similar(a: str, b: str) -> bool:
    short, long_ = sorted((a, b), key=len)
    if (_HANGUL.search(short) and len(short) >= 2 or len(short) >= 3) and short in long_:
        return True
    return SequenceMatcher(None, _jamo(a), _jamo(b)).ratio() >= _SIMILARITY


def normalize(names: list[str]) -> list[NormalizedName]:
    results: dict[str, NormalizedName] = {}
    unmatched: dict[str, list[str]] = {}  # 비교 키 → 정리된 표시 이름들
    counts: dict[str, int] = {}
    for raw in names:
        cleaned = clean(raw)
        key = to_key(cleaned) or to_key(raw)
        service = match_dictionary(key) or match_dictionary(to_key(raw))
        if service:
            results[raw] = NormalizedName(raw, service.name, service.category, service.subscription, "dictionary")
        else:
            unmatched.setdefault(key, []).append(cleaned)
            counts[key] = counts.get(key, 0) + 1

    # 사전에 없는 이름끼리 유사도로 묶는다(작은 데이터라 모든 쌍을 비교하는 단일 연결 클러스터링)
    keys = list(unmatched)
    parent = {k: k for k in keys}

    def find(k: str) -> str:
        while parent[k] != k:
            parent[k] = parent[parent[k]]
            k = parent[k]
        return k

    for i, a in enumerate(keys):
        for b in keys[i + 1:]:
            if a and b and similar(a, b):
                parent[find(a)] = find(b)

    clusters: dict[str, list[str]] = {}
    for k in keys:
        clusters.setdefault(find(k), []).append(k)
    canonical: dict[str, str] = {}
    for members in clusters.values():
        # 가장 많이 나온 이름, 같으면 짧은 이름을 대표로
        best = min(members, key=lambda k: (-counts[k], len(k)))
        for k in members:
            canonical[k] = unmatched[best][0]

    for raw in names:
        if raw in results:
            continue
        cleaned = clean(raw)
        key = to_key(cleaned) or to_key(raw)
        name = canonical.get(key, cleaned)
        method = "similarity" if to_key(name) != key else "cleaned"
        results[raw] = NormalizedName(raw, name, None, False, method)
    return [results[raw] for raw in names]

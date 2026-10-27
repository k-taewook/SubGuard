from fastapi.testclient import TestClient

from app.main import app
from app.normalize.normalizer import clean, normalize


def names(results):
    return [r.normalized for r in results]


def test_clean_removes_payment_prefix_legal_suffix_and_billing_words():
    assert clean("NAVERPAY*넷플릭스") == "넷플릭스"
    assert clean("PAYPAL *SPOTIFY") == "SPOTIFY"
    assert clean("NETFLIX.COM") == "NETFLIX"
    assert clean("(주)우아한형제들") == "우아한형제들"
    assert clean("OPENAI *CHATGPT SUBSCR") == "OPENAI CHATGPT"
    assert clean("KT통신요금") == "KT통신"


def test_dictionary_joins_korean_english_and_card_statement_names():
    raws = ["넷플릭스", "Netflix", "NETFLIX.COM", "NAVERPAY*넷플릭스", "넷플릭스코리아"]
    assert set(names(normalize(raws))) == {"Netflix"}
    r = normalize(["OPENAI *CHATGPT SUBSCR", "ChatGPT", "GOOGLE*YOUTUBE", "유튜브프리미엄", "YouTube Premium"])
    assert names(r) == ["ChatGPT", "ChatGPT", "YouTube Premium", "YouTube Premium", "YouTube Premium"]
    assert all(x.method == "dictionary" and x.subscription for x in r)


def test_longest_alias_wins_and_short_alias_needs_boundary():
    assert names(normalize(["쿠팡와우", "쿠팡 와우 멤버십 정기결제", "쿠팡", "쿠팡플레이"])) == \
        ["쿠팡 와우", "쿠팡 와우", "쿠팡", "쿠팡플레이"]
    assert names(normalize(["YouTube Music", "유튜브"])) == ["YouTube Music", "YouTube Premium"]
    r = normalize(["KT통신요금", "KTX 승차권"])
    assert (r[0].normalized, r[0].category) == ("KT", "통신")
    assert r[1].method != "dictionary"  # "ktx"는 KT로 묶지 않는다


def test_unknown_names_are_clustered_by_similarity():
    r = normalize(["스타벅스", "스타벅스 강남점", "스타벅쓰", "GS25 샘플점", "GS25", "이마트"])
    assert names(r)[:3] == ["스타벅스"] * 3
    assert names(r)[3:5] == ["GS25", "GS25"]
    assert r[5].normalized == "이마트" and r[5].method == "cleaned"
    assert r[1].method == "similarity"
    assert all(x.category is None and not x.subscription for x in r)


def test_google_ai_pro_gemini_and_google_one_storage_are_separated():
    r = normalize(["Google One 정기 구독(Google AI Pro (5 TB))", "Gemini Advanced", "Google AI Pro", "Google One 100GB"])
    assert names(r) == ["Google AI Pro (Gemini)"] * 3 + ["Google One"]


def test_normalize_endpoint_keeps_input_order():
    res = TestClient(app).post("/normalize", json={"names": ["SPOTIFY", "스포티파이", "이마트"]})
    assert res.status_code == 200
    body = res.json()["results"]
    assert [b["normalized"] for b in body] == ["Spotify", "Spotify", "이마트"]
    assert body[0]["category"] == "음악"


def test_app_stores_are_payment_channels_not_subscriptions():
    for raw in ["Apple Services", "APPLE.COM/BILL", "App Store"]:
        r = normalize([raw])[0]
        assert (r.normalized, r.category, r.subscription) == ("App Store", "앱마켓", False)
    # 앱마켓 이름 뒤에 구체적인 서비스가 붙으면 그 서비스
    assert names(normalize(["Google Play YouTube Premium", "GOOGLE*YOUTUBE"])) == ["YouTube Premium", "YouTube Premium"]

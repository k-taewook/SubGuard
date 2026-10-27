# 자주 쓰는 구독·정기결제 서비스의 대표 이름·카테고리·별칭 사전(한글·영어 표기를 하나로 묶기 위한 시드)
from dataclasses import dataclass


@dataclass(frozen=True)
class Service:
    name: str
    category: str
    subscription: bool  # 구독·정기결제 성격의 서비스인지(구독 후보 판단에 사용)
    aliases: tuple[str, ...]


SERVICES: tuple[Service, ...] = (
    # 영상
    Service("Netflix", "영상", True, ("netflix", "넷플릭스")),
    Service("YouTube Premium", "영상", True, ("youtubepremium", "유튜브프리미엄", "youtube", "유튜브")),
    Service("Disney+", "영상", True, ("disneyplus", "disney+", "디즈니플러스", "디즈니+")),
    Service("TVING", "영상", True, ("tving", "티빙")),
    Service("Wavve", "영상", True, ("wavve", "웨이브")),
    Service("Watcha", "영상", True, ("watcha", "왓챠")),
    Service("쿠팡플레이", "영상", True, ("coupangplay", "쿠팡플레이")),
    Service("Apple TV+", "영상", True, ("appletv", "애플tv")),
    Service("Laftel", "영상", True, ("laftel", "라프텔")),
    # 음악
    Service("Spotify", "음악", True, ("spotify", "스포티파이")),
    Service("Melon", "음악", True, ("melon", "멜론")),
    Service("Genie", "음악", True, ("genie", "지니뮤직", "지니")),
    Service("FLO", "음악", True, ("floapp", "플로")),
    Service("Bugs", "음악", True, ("bugs", "벅스")),
    Service("Apple Music", "음악", True, ("applemusic", "애플뮤직")),
    Service("YouTube Music", "음악", True, ("youtubemusic", "유튜브뮤직")),
    # 클라우드·생산성
    Service("iCloud", "클라우드", True, ("icloud", "아이클라우드")),
    Service("Google One", "클라우드", True, ("googleone", "구글원")),
    Service("카카오톡 톡클라우드", "클라우드", True, ("톡클라우드", "톡서랍", "talkcloud")),
    Service("Microsoft 365", "생산성", True, ("microsoft365", "office365", "마이크로소프트365")),
    Service("Notion", "생산성", True, ("notion", "노션")),
    Service("Adobe", "생산성", True, ("adobe", "어도비")),
    Service("Dropbox", "클라우드", True, ("dropbox", "드롭박스")),
    # AI
    Service("ChatGPT", "AI", True, ("chatgpt", "openai", "챗gpt", "챗지피티")),
    Service("Claude", "AI", True, ("claude", "anthropic", "클로드")),
    # Google AI Pro는 Gemini가 포함된 Google One 요금제. "Google One 정기 구독(Google AI Pro)"처럼 둘 다 적혀 있으면
    # 더 긴 별칭(googleaipro)이 이겨서 이쪽으로 묶이고, 저장공간만 쓰는 요금제는 위의 Google One으로 남는다
    Service("Google AI Pro (Gemini)", "AI", True,
            ("googleaipro", "googleoneaipremium", "aipremium", "geminiadvanced", "geminipro", "gemini", "제미나이",
             "구글aipro")),
    Service("Midjourney", "AI", True, ("midjourney", "미드저니")),
    # 멤버십·쇼핑
    Service("쿠팡 와우", "멤버십", True, ("쿠팡와우", "와우멤버십", "coupangwow")),
    Service("네이버플러스 멤버십", "멤버십", True, ("네이버플러스", "naverplus")),
    Service("배민클럽", "멤버십", True, ("배민클럽", "baeminclub")),
    Service("요기패스", "멤버십", True, ("요기패스", "yogipass")),
    Service("쿠팡", "쇼핑", False, ("coupang", "쿠팡")),
    Service("배달의민족", "배달", False, ("배달의민족", "배민", "baemin")),
    # 앱마켓(결제 창구). 카드 명세서의 "APPLE.COM/BILL"이나 간편결제 영수증의 "Apple Services"처럼 어떤 앱의 결제인지는
    # 적혀 있지 않아 구독으로 보지 않고, backend가 같은 금액·주기의 구독을 찾아 묶는다
    Service("App Store", "앱마켓", False, ("appstore", "appleservices", "applecombill", "itunes")),
    Service("Google Play", "앱마켓", False, ("googleplay",)),
    # 도서
    Service("밀리의서재", "도서", True, ("밀리의서재", "millie")),
    Service("리디", "도서", True, ("ridi", "리디")),
    Service("윌라", "도서", True, ("welaaa", "윌라")),
    # 통신
    Service("KT", "통신", True, ("kt통신", "ktmobile", "kt")),
    Service("SK텔레콤", "통신", True, ("skt", "sk텔레콤", "sktelecom")),
    Service("LG U+", "통신", True, ("lgu+", "lguplus", "엘지유플러스", "lg유플러스")),
)

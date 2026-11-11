package com.subguard.backend.chat;

import java.util.List;

// 서비스명 매칭의 기본 사전(ai-service/app/normalize/aliases.py의 구독 서비스와 별칭을 옮긴 것). 별칭마다 벡터 한 줄로 넣는다
final class ServiceCatalog {

    private ServiceCatalog() {
    }

    // subscription=false: 구독이 아닌 흔한 가맹점. 짧은 이름은 소리가 비슷하면 벡터가 가깝게 나와서
    // ("스타벅스"가 "벅스"와 거리 0.15) 이런 가맹점을 사전에 넣어 두어야 엉뚱한 구독으로 붙지 않는다
    record Entry(String name, String category, List<String> aliases, boolean subscription) {
        Entry(String name, String category, List<String> aliases) {
            this(name, category, aliases, true);
        }
    }

    static final String NOT_SUBSCRIPTION = "구독 아님";

    static final List<Entry> SEED = List.of(
            new Entry("Netflix", "영상", List.of("Netflix", "넷플릭스")),
            new Entry("YouTube Premium", "영상", List.of("YouTube Premium", "유튜브 프리미엄", "유튜브")),
            new Entry("Disney+", "영상", List.of("Disney+", "디즈니플러스")),
            new Entry("TVING", "영상", List.of("TVING", "티빙")),
            new Entry("Wavve", "영상", List.of("Wavve", "웨이브")),
            new Entry("Watcha", "영상", List.of("Watcha", "왓챠")),
            new Entry("쿠팡플레이", "영상", List.of("쿠팡플레이", "Coupang Play")),
            new Entry("Apple TV+", "영상", List.of("Apple TV+", "애플TV")),
            new Entry("Laftel", "영상", List.of("Laftel", "라프텔")),
            new Entry("Spotify", "음악", List.of("Spotify", "스포티파이")),
            new Entry("Melon", "음악", List.of("Melon", "멜론")),
            new Entry("Genie", "음악", List.of("Genie", "지니뮤직")),
            new Entry("FLO", "음악", List.of("FLO", "플로")),
            new Entry("Bugs", "음악", List.of("Bugs", "벅스")),
            new Entry("Apple Music", "음악", List.of("Apple Music", "애플뮤직")),
            new Entry("YouTube Music", "음악", List.of("YouTube Music", "유튜브 뮤직")),
            new Entry("iCloud", "클라우드", List.of("iCloud", "아이클라우드")),
            new Entry("Google One", "클라우드", List.of("Google One", "구글 원")),
            new Entry("카카오톡 톡클라우드", "클라우드", List.of("톡클라우드", "톡서랍")),
            new Entry("Microsoft 365", "생산성", List.of("Microsoft 365", "Office 365", "마이크로소프트 365")),
            new Entry("Notion", "생산성", List.of("Notion", "노션")),
            new Entry("Adobe", "생산성", List.of("Adobe", "어도비")),
            new Entry("Dropbox", "클라우드", List.of("Dropbox", "드롭박스")),
            new Entry("ChatGPT", "AI", List.of("ChatGPT", "OpenAI", "챗GPT", "챗지피티")),
            new Entry("Claude", "AI", List.of("Claude", "Anthropic", "클로드")),
            new Entry("Google AI Pro (Gemini)", "AI", List.of("Google AI Pro", "Gemini", "제미나이")),
            new Entry("Midjourney", "AI", List.of("Midjourney", "미드저니")),
            new Entry("쿠팡 와우", "멤버십", List.of("쿠팡 와우", "와우 멤버십", "Coupang WOW")),
            new Entry("네이버플러스 멤버십", "멤버십", List.of("네이버플러스 멤버십", "Naver Plus")),
            new Entry("배민클럽", "멤버십", List.of("배민클럽", "Baemin Club")),
            new Entry("요기패스", "멤버십", List.of("요기패스", "Yogi Pass")),
            new Entry("밀리의서재", "도서", List.of("밀리의서재", "Millie")),
            new Entry("리디", "도서", List.of("리디", "RIDI")),
            new Entry("윌라", "도서", List.of("윌라", "Welaaa")),
            new Entry("KT", "통신", List.of("KT", "KT 통신요금")),
            new Entry("SK텔레콤", "통신", List.of("SK텔레콤", "SKT")),
            new Entry("LG U+", "통신", List.of("LG U+", "LG유플러스", "엘지유플러스")),
            // 구독이 아닌 가맹점(ai-service 사전의 쿠팡·배달의민족처럼 구독 판단에서 빼는 이름)
            new Entry("스타벅스", NOT_SUBSCRIPTION, List.of("스타벅스", "Starbucks"), false),
            new Entry("카페", NOT_SUBSCRIPTION, List.of("이디야커피", "투썸플레이스", "메가커피", "커피"), false),
            new Entry("편의점", NOT_SUBSCRIPTION, List.of("GS25", "CU", "세븐일레븐", "편의점"), false),
            new Entry("마트", NOT_SUBSCRIPTION, List.of("이마트", "홈플러스", "롯데마트", "다이소"), false),
            new Entry("쿠팡", NOT_SUBSCRIPTION, List.of("쿠팡", "Coupang"), false),
            new Entry("배달의민족", NOT_SUBSCRIPTION, List.of("배달의민족", "배민", "요기요"), false),
            new Entry("서점", NOT_SUBSCRIPTION, List.of("교보문고", "영풍문고", "알라딘"), false),
            new Entry("올리브영", NOT_SUBSCRIPTION, List.of("올리브영", "Olive Young"), false));
}

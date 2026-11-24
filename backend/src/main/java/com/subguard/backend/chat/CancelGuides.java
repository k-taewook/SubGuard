package com.subguard.backend.chat;

import org.springframework.ai.document.Document;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;

// RAG 시드 문서: 서비스별 해지 방법 안내(직접 정리한 일반 안내라 메뉴 이름은 바뀔 수 있다). 모든 사용자가 같이 쓴다
final class CancelGuides {

    private CancelGuides() {
    }

    private static final Map<String, String> GUIDES = Map.ofEntries(
            Map.entry("Netflix", "넷플릭스(Netflix) 해지 방법: 웹(netflix.com)에 로그인해 계정 > 멤버십 취소를 누른다. "
                    + "해지해도 이미 낸 결제 기간이 끝날 때까지는 볼 수 있다. 통신사·앱스토어 등 다른 곳에서 결제했다면 그곳에서 해지해야 한다."),
            Map.entry("YouTube Premium", "유튜브 프리미엄(YouTube Premium) 해지 방법: youtube.com/paid_memberships 또는 앱의 "
                    + "프로필 > 구매 항목 및 멤버십 > 멤버십 관리 > 비활성화. 남은 결제 기간까지는 혜택이 유지된다. "
                    + "iPhone 앱에서 가입했다면 Apple 구독에서 해지한다."),
            Map.entry("Disney+", "디즈니플러스(Disney+) 해지 방법: 웹에서 계정 > 구독 > 구독 취소. 결제 기간이 끝날 때까지 이용할 수 있다."),
            Map.entry("TVING", "티빙(TVING) 해지 방법: 티빙 웹·앱의 마이 > 이용권 관리에서 정기결제를 해지한다. 남은 기간은 그대로 이용할 수 있다."),
            Map.entry("Wavve", "웨이브(Wavve) 해지 방법: 웨이브 웹·앱의 마이 > 이용권에서 자동결제를 해지한다."),
            Map.entry("Watcha", "왓챠(Watcha) 해지 방법: 왓챠 설정 > 구독 정보에서 구독을 해지한다. 다음 결제일 전까지 해지해야 다음 달 결제가 되지 않는다."),
            Map.entry("Spotify", "스포티파이(Spotify) 해지 방법: spotify.com 계정 페이지 > 구독 관리 > Premium 취소. "
                    + "취소 후 다음 결제일부터 무료 요금제로 바뀐다."),
            Map.entry("Melon", "멜론(Melon) 해지 방법: 멜론 웹·앱의 마이 > 이용권 관리에서 이용권 해지를 신청한다."),
            Map.entry("ChatGPT", "ChatGPT Plus 해지 방법: ChatGPT 설정 > 구독(플랜) 관리 > 구독 취소. "
                    + "iPhone·Android 앱에서 결제했다면 App Store나 Google Play 구독에서 해지해야 한다. 남은 기간까지는 계속 쓸 수 있다."),
            Map.entry("쿠팡 와우", "쿠팡 와우 멤버십 해지 방법: 쿠팡 앱 마이쿠팡 > 와우 멤버십 > 멤버십 해지. "
                    + "해지하면 무료배송·쿠팡플레이 등 혜택도 함께 끝난다."),
            Map.entry("네이버플러스 멤버십", "네이버플러스 멤버십 해지 방법: 네이버플러스 멤버십 페이지 > 멤버십 관리에서 해지한다."),
            Map.entry("App Store", "App Store(애플)로 결제한 구독 해지 방법: iPhone 설정 > 내 이름 > 구독 > 해당 구독 > 구독 취소. "
                    + "앱스토어로 결제한 구독은 서비스 웹사이트에서 해지되지 않는다."),
            Map.entry("Google Play", "Google Play로 결제한 구독 해지 방법: Play 스토어 앱 > 프로필 > 결제 및 정기 결제 > 정기 결제 > 해당 구독 > 정기 결제 취소."),
            Map.entry("iCloud", "iCloud+ 해지 방법: iPhone 설정 > 내 이름 > iCloud > 저장 공간 관리 > 저장 공간 요금제 변경 > 다운그레이드 옵션에서 무료 5GB를 고른다."),
            Map.entry("일반", "구독 해지 일반 안내: 대부분의 구독은 해지해도 이미 결제한 기간이 끝날 때까지 쓸 수 있고, 남은 기간 환불 여부는 서비스마다 다르다. "
                    + "다음 결제일 하루 이틀 전에는 해지해 두는 것이 안전하다. 어디서 결제했는지(웹·앱스토어·통신사)에 따라 해지하는 곳이 다르다."));

    static List<Document> documents() {
        return GUIDES.entrySet().stream()
                .map(e -> Document.builder()
                        .id(id("guide:" + e.getKey()))
                        .text(e.getValue())
                        .metadata(Map.<String, Object>of("type", "guide", "service", e.getKey()))
                        .build())
                .toList();
    }

    // 같은 문서는 같은 ID로 넣어 다시 넣어도 쌓이지 않고 덮어쓴다
    static String id(String key) {
        return UUID.nameUUIDFromBytes(key.getBytes(StandardCharsets.UTF_8)).toString();
    }
}

package com.subguard.backend.subscription;

import java.util.List;
import java.util.Map;

// 서비스별 해지(구독 관리) 페이지 주소. 실제로 계정·구독 관리 페이지로 이어지는 것을 확인한 곳만 넣는다(2026-11 확인).
// 주소가 없는 서비스는 화면에서 "앱의 구독 관리에서 해지"로 안내한다
final class CancelLinks {

    private static final String APPLE = "https://support.apple.com/ko-kr/118428";
    private static final String GOOGLE_PLAY = "https://play.google.com/store/account/subscriptions";

    private static final Map<String, String> BY_SERVICE = Map.ofEntries(
            Map.entry("Netflix", "https://www.netflix.com/cancelplan"),
            Map.entry("YouTube Premium", "https://www.youtube.com/paid_memberships"),
            Map.entry("YouTube Music", "https://www.youtube.com/paid_memberships"),
            Map.entry("Disney+", "https://www.disneyplus.com/account/subscription"),
            Map.entry("Watcha", "https://watcha.com/settings"),
            Map.entry("Spotify", "https://www.spotify.com/kr-ko/account/subscription/"),
            Map.entry("Apple Music", APPLE),
            Map.entry("Apple TV+", APPLE),
            Map.entry("iCloud", APPLE),
            Map.entry("App Store", APPLE),
            Map.entry("Google Play", GOOGLE_PLAY),
            Map.entry("Google One", "https://one.google.com/storage/management"),
            Map.entry("Google AI Pro (Gemini)", "https://one.google.com/storage/management"),
            Map.entry("Microsoft 365", "https://account.microsoft.com/services"),
            Map.entry("Notion", "https://www.notion.com/help/upgrade-or-downgrade-your-plan"),
            Map.entry("Adobe", "https://account.adobe.com/plans"),
            Map.entry("Dropbox", "https://www.dropbox.com/account/plan"),
            Map.entry("ChatGPT", "https://chatgpt.com/#settings/Subscription"),
            Map.entry("Claude", "https://claude.ai/settings/billing"),
            Map.entry("Midjourney", "https://www.midjourney.com/account"),
            Map.entry("네이버플러스 멤버십", "https://nid.naver.com/membership/my"));

    private CancelLinks() {
    }

    // 서비스 이름으로 찾고, 없으면 앱마켓(App Store·Google Play)으로 결제한 구독은 앱마켓의 구독 관리 페이지
    static String of(String name, List<String> rawNames) {
        String url = BY_SERVICE.get(name);
        if (url != null) {
            return url;
        }
        for (String raw : rawNames) {
            String lower = raw.toLowerCase();
            if (lower.contains("app store") || lower.contains("apple")) {
                return APPLE;
            }
            if (lower.contains("google play")) {
                return GOOGLE_PLAY;
            }
        }
        return null;
    }
}

package com.subguard.backend.mail;

import jakarta.mail.Address;
import jakarta.mail.internet.InternetAddress;

import java.util.List;
import java.util.Locale;

// 메일을 가져올지 정하는 1차 필터. 넓게 가져오고, 실제로 구독과 관련 있는지는 ai-service가 분류해 '기타'는 저장하지 않는다
public final class ReceiptKeywords {

    // 결제·영수증뿐 아니라 갱신·해지·체험 종료·가격 변경·결제 실패 같은 안내 메일도 놓치지 않도록 제목 키워드를 넓게 둔다.
    // "주문·구매·프리미엄·혜택"은 쇼핑·광고 메일이 너무 많아 수집 한도를 채워 버리므로 넣지 않는다
    static final List<String> KEYWORDS = List.of(
            // 결제·청구
            "영수증", "결제", "청구", "납부", "출금", "자동이체", "승인", "인보이스", "명세서", "고지서", "환불",
            // 구독·요금제
            "구독", "갱신", "정기", "멤버십", "이용권", "요금제", "플랜", "요금", "이용료", "회비", "월회비", "연회비",
            "가격", "업그레이드", "다운그레이드",
            // 기간·해지
            "체험", "종료", "해지", "취소", "만료", "만기", "연장", "재개", "일시정지", "이용 기간", "이용기간",
            // 영어
            "receipt", "invoice", "statement", "bill", "payment", "paid", "charge", "refund", "order",
            "subscription", "subscribe", "membership", "plan", "renew", "renewal", "auto-renew",
            "trial", "cancel", "expire", "expiring", "expired", "upgrade", "downgrade", "price", "pricing",
            "declined", "failed");

    // 제목에 위 키워드가 없어도 가져올 구독·결제 발신 주소("Google AI Pro 체험판이 종료되었습니다" 같은 메일).
    // '@'가 있으면 정확한 주소, 없으면 도메인. 광고 메일이 많은 쇼핑몰 도메인은 넣지 않는다
    static final List<String> SENDERS = List.of(
            "googleone-noreply@google.com", "googleplay-noreply@google.com", "payments-noreply@google.com",
            "no_reply@email.apple.com", "info@account.netflix.com", "no-reply@spotify.com", "noreply@tm.openai.com");

    private ReceiptKeywords() {
    }

    public static String gmailQuery() {
        // {A B}는 Gmail 검색에서 A 또는 B
        // 띄어쓰기·하이픈이 있는 말("이용 기간", "auto-renew")은 따옴표로 묶어야 한 단어로 검색된다(하이픈은 Gmail에서 '제외'라는 뜻)
        List<String> terms = KEYWORDS.stream().map(k -> k.contains(" ") || k.contains("-") ? "\"" + k + "\"" : k).toList();
        return "{subject:(" + String.join(" OR ", terms) + ") from:(" + String.join(" OR ", SENDERS)
                + ")} newer_than:1y";
    }

    public static boolean matches(String subject) {
        if (subject == null) {
            return false;
        }
        String lower = subject.toLowerCase(Locale.ROOT);
        return KEYWORDS.stream().anyMatch(lower::contains);
    }

    public static boolean matchesSender(Address[] from) {
        if (from == null || from.length == 0 || !(from[0] instanceof InternetAddress address)
                || address.getAddress() == null) {
            return false;
        }
        String email = address.getAddress().toLowerCase(Locale.ROOT);
        return SENDERS.stream().anyMatch(s -> s.contains("@") ? email.equals(s)
                : email.endsWith("@" + s) || email.endsWith("." + s));
    }
}

package com.subguard.backend.mail;

import java.util.List;
import java.util.Locale;

public final class ReceiptKeywords {

    static final List<String> KEYWORDS = List.of(
            "영수증", "결제", "구독", "청구", "갱신", "자동이체",
            "receipt", "invoice", "subscription", "payment", "billing", "renewal", "order");

    private ReceiptKeywords() {
    }

    public static String gmailQuery() {
        return "subject:(" + String.join(" OR ", KEYWORDS) + ") newer_than:1y";
    }

    public static boolean matches(String subject) {
        if (subject == null) {
            return false;
        }
        String lower = subject.toLowerCase(Locale.ROOT);
        return KEYWORDS.stream().anyMatch(lower::contains);
    }
}

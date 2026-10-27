package com.subguard.backend.mail;

import jakarta.mail.Address;
import jakarta.mail.internet.AddressException;
import jakarta.mail.internet.InternetAddress;

import java.io.ByteArrayOutputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// 메일 헤더(발신자 이름·제목)의 인코딩된 글자(=?utf-8?B?...?=)를 푼다. 메일 라이브러리는 표준 형태만 풀어서,
// 카카오페이처럼 따옴표 안에 넣거나("\"=?utf-8?B?...?=\"") 한 글자를 두 조각으로 나눠 보내면 인코딩된 그대로 남는다
final class MailHeaders {

    private static final Pattern ENCODED_WORD = Pattern.compile("=\\?([^?\\s]+)\\?([BbQq])\\?([^?\\s]*)\\?=");

    private MailHeaders() {
    }

    static String subject(String subject) {
        if (subject == null || !subject.contains("=?")) {
            return subject;
        }
        return unquote(decode(subject));
    }

    // "이름 <주소>" 형태로 돌려준다. 이름이 없으면 주소만
    static String sender(Address[] from) {
        if (from == null || from.length == 0) {
            return null;
        }
        if (!(from[0] instanceof InternetAddress address)) {
            return decode(from[0].toString());
        }
        String personal = address.getPersonal();
        String name = personal == null ? null : unquote(decode(personal)).replace("\"", "").strip();
        if (name == null || name.isEmpty()) {
            return address.getAddress();
        }
        return name + " <" + address.getAddress() + ">";
    }

    // Gmail API는 From 헤더를 문자열 그대로 준다
    static String sender(String header) {
        if (header == null || !header.contains("=?")) {
            return header;
        }
        try {
            return sender(InternetAddress.parseHeader(header, false));
        } catch (AddressException e) {
            return decode(header);
        }
    }

    // 인코딩된 조각을 풀고, 같은 문자셋으로 이어지는 조각은 바이트를 이어 붙인 뒤 한 번에 푼다(조각 사이 공백은 버린다)
    static String decode(String text) {
        if (text == null || !text.contains("=?")) {
            return text;
        }
        StringBuilder out = new StringBuilder();
        ByteArrayOutputStream pending = new ByteArrayOutputStream();
        String pendingKey = null;
        Charset pendingCharset = null;
        int last = 0;
        Matcher m = ENCODED_WORD.matcher(text);
        while (m.find()) {
            byte[] bytes = bytesOf(m.group(2), m.group(3));
            if (bytes == null) {
                continue;
            }
            String gap = text.substring(last, m.start());
            String key = (m.group(1) + "?" + m.group(2)).toUpperCase();
            if (pendingKey == null || !gap.isBlank()) {
                flush(out, pending, pendingCharset);
                out.append(gap);
            } else if (!key.equals(pendingKey)) {
                flush(out, pending, pendingCharset);
            }
            pending.writeBytes(bytes);
            pendingKey = key;
            pendingCharset = charsetOf(m.group(1));
            last = m.end();
        }
        flush(out, pending, pendingCharset);
        out.append(text.substring(last));
        return out.toString();
    }

    private static void flush(StringBuilder out, ByteArrayOutputStream pending, Charset charset) {
        if (pending.size() > 0) {
            out.append(pending.toString(charset == null ? StandardCharsets.UTF_8 : charset));
            pending.reset();
        }
    }

    private static Charset charsetOf(String name) {
        // RFC 2231의 언어 표시("utf-8*ko")는 뺀다
        String charset = name.split("\\*", 2)[0];
        try {
            return Charset.forName(charset);
        } catch (RuntimeException e) {
            return StandardCharsets.UTF_8;
        }
    }

    private static byte[] bytesOf(String encoding, String data) {
        try {
            if (encoding.equalsIgnoreCase("B")) {
                return Base64.getMimeDecoder().decode(data);
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            for (int i = 0; i < data.length(); i++) {
                char c = data.charAt(i);
                if (c == '_') {
                    out.write(' ');
                } else if (c == '=' && i + 2 < data.length()) {
                    out.write(Integer.parseInt(data.substring(i + 1, i + 3), 16));
                    i += 2;
                } else {
                    out.write(c);
                }
            }
            return out.toByteArray();
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    // 앞뒤를 감싼 따옴표를 벗긴다("\"카카오페이\"" → 카카오페이)
    private static String unquote(String text) {
        String value = text.strip();
        while (value.length() >= 2 && value.startsWith("\"") && value.endsWith("\"")) {
            value = value.substring(1, value.length() - 1).replace("\\\"", "\"").strip();
        }
        return value;
    }
}

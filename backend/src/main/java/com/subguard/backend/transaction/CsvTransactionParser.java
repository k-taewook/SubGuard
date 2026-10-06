package com.subguard.backend.transaction;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// 은행·카드사 거래내역 CSV의 인코딩을 판별하고, 열 이름으로 날짜·가맹점·출금액을 찾아 공통 형식으로 바꾼다
public final class CsvTransactionParser {

    // 은행·카드사마다 열 이름이 달라서 같은 의미의 이름을 우선순위 순서로 나열한다
    private static final List<String> DATE_HEADERS = List.of(
            "거래일시", "거래일자", "거래일", "이용일시", "이용일자", "이용일", "승인일시", "승인일자",
            "결제일자", "결제일", "일자", "날짜");
    private static final List<String> MERCHANT_HEADERS = List.of(
            "가맹점명", "이용가맹점", "이용하신가맹점", "가맹점", "이용처", "사용처", "상호명",
            "기재내용", "거래내용", "내용", "받는분", "적요");
    private static final List<String> WITHDRAWAL_HEADERS = List.of(
            "출금액", "출금금액", "출금", "찾으신금액", "지급액", "지급금액");
    private static final List<String> AMOUNT_HEADERS = List.of(
            "이용금액", "결제금액", "승인금액", "거래금액", "금액");
    private static final List<String> TYPE_HEADERS = List.of(
            "구분", "거래구분", "입출금구분", "거래유형", "승인구분", "상태");

    private static final int HEADER_SEARCH_ROWS = 30;
    private static final BigDecimal MAX_AMOUNT = new BigDecimal("9999999999.99");
    private static final Pattern DATE = Pattern.compile("(\\d{4})\\s*[.\\-/년]\\s*(\\d{1,2})\\s*[.\\-/월]\\s*(\\d{1,2})");
    private static final Pattern COMPACT_DATE = Pattern.compile("^(\\d{4})(\\d{2})(\\d{2})");

    private CsvTransactionParser() {
    }

    public record ParsedTransaction(LocalDate paidAt, String merchant, BigDecimal amount) {
    }

    public record ParseResult(String encoding, String dateColumn, String merchantColumn, String amountColumn,
                              List<ParsedTransaction> transactions, int skipped) {
    }

    private record Header(int rowIndex, List<String> names, int date, List<Integer> merchants, int amount,
                          boolean withdrawalColumn, int type) {
    }

    public static ParseResult parse(byte[] bytes) {
        String encoding = isUtf8(bytes) ? "UTF-8" : "EUC-KR";
        String text = new String(bytes, encoding.equals("UTF-8") ? StandardCharsets.UTF_8 : Charset.forName("MS949"));
        if (text.startsWith("﻿")) {
            text = text.substring(1);
        }
        List<List<String>> rows = readRows(text);
        if (rows.isEmpty()) {
            throw new CsvFormatException("빈 파일입니다.");
        }
        Header header = findHeader(rows);

        List<ParsedTransaction> transactions = new ArrayList<>();
        int skipped = 0;
        for (List<String> row : rows.subList(header.rowIndex() + 1, rows.size())) {
            if (row.stream().allMatch(String::isBlank)) {
                continue;
            }
            ParsedTransaction transaction = toTransaction(header, row);
            if (transaction == null) {
                skipped++;
            } else {
                transactions.add(transaction);
            }
        }
        return new ParseResult(encoding,
                header.names().get(header.date()),
                header.names().get(header.merchants().get(0)),
                header.names().get(header.amount()),
                transactions, skipped);
    }

    // 엑셀에서 CSV로 저장하면 EUC-KR(CP949), "CSV UTF-8"로 저장하면 UTF-8이 되므로 UTF-8로 읽히는지부터 확인한다
    static boolean isUtf8(byte[] bytes) {
        try {
            StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes));
            return true;
        } catch (CharacterCodingException e) {
            return false;
        }
    }

    static List<List<String>> readRows(String text) {
        List<List<String>> rows = new ArrayList<>();
        List<String> row = new ArrayList<>();
        StringBuilder field = new StringBuilder();
        boolean quoted = false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (quoted) {
                if (c == '"' && i + 1 < text.length() && text.charAt(i + 1) == '"') {
                    field.append('"');
                    i++;
                } else if (c == '"') {
                    quoted = false;
                } else {
                    field.append(c);
                }
            } else if (c == '"') {
                quoted = true;
            } else if (c == ',') {
                row.add(field.toString().trim());
                field.setLength(0);
            } else if (c == '\r' || c == '\n') {
                if (c == '\r' && i + 1 < text.length() && text.charAt(i + 1) == '\n') {
                    i++;
                }
                row.add(field.toString().trim());
                field.setLength(0);
                rows.add(row);
                row = new ArrayList<>();
            } else {
                field.append(c);
            }
        }
        if (field.length() > 0 || !row.isEmpty()) {
            row.add(field.toString().trim());
            rows.add(row);
        }
        return rows;
    }

    // 조회기간·계좌번호 같은 안내 줄이 위에 붙어 있을 수 있어 앞쪽 몇 줄에서 열 이름 줄을 찾는다
    private static Header findHeader(List<List<String>> rows) {
        for (int r = 0; r < Math.min(rows.size(), HEADER_SEARCH_ROWS); r++) {
            List<String> names = rows.get(r);
            List<String> normalized = names.stream().map(CsvTransactionParser::normalizeHeader).toList();
            int date = indexOf(normalized, DATE_HEADERS);
            List<Integer> merchants = MERCHANT_HEADERS.stream()
                    .map(normalized::indexOf).filter(i -> i >= 0).toList();
            int withdrawal = indexOf(normalized, WITHDRAWAL_HEADERS);
            int amount = withdrawal >= 0 ? withdrawal : indexOf(normalized, AMOUNT_HEADERS);
            if (date >= 0 && !merchants.isEmpty() && amount >= 0) {
                return new Header(r, names, date, merchants, amount, withdrawal >= 0, indexOf(normalized, TYPE_HEADERS));
            }
        }
        throw new CsvFormatException("거래일자·가맹점(내용)·금액 열을 찾지 못했습니다. 은행·카드사에서 내려받은 거래내역 CSV인지 확인하세요. "
                + "엑셀(xlsx) 파일은 엑셀에서 '다른 이름으로 저장 → CSV'로 바꿔서 올려주세요.");
    }

    static String normalizeHeader(String name) {
        return name.replace("﻿", "").replaceAll("\\(.*?\\)", "").replaceAll("\\s", "");
    }

    private static int indexOf(List<String> normalized, List<String> aliases) {
        for (String alias : aliases) {
            int index = normalized.indexOf(alias);
            if (index >= 0) {
                return index;
            }
        }
        return -1;
    }

    // 입금·취소·합계 줄처럼 결제로 볼 수 없는 줄은 null을 돌려 제외한다
    private static ParsedTransaction toTransaction(Header header, List<String> row) {
        String type = cell(row, header.type());
        if (type.contains("입금") || type.contains("취소")) {
            return null;
        }
        LocalDate paidAt = parseDate(cell(row, header.date()));
        BigDecimal amount = parseAmount(cell(row, header.amount()));
        String merchant = header.merchants().stream()
                .map(i -> cell(row, i)).filter(v -> !v.isBlank()).findFirst().orElse("");
        if (paidAt == null || amount == null || merchant.isBlank()
                || amount.signum() <= 0 || amount.compareTo(MAX_AMOUNT) > 0) {
            return null;
        }
        return new ParsedTransaction(paidAt, merchant.length() > 255 ? merchant.substring(0, 255) : merchant, amount);
    }

    private static String cell(List<String> row, int index) {
        return index >= 0 && index < row.size() ? row.get(index) : "";
    }

    static LocalDate parseDate(String value) {
        Matcher m = DATE.matcher(value);
        if (!m.find()) {
            m = COMPACT_DATE.matcher(value);
            if (!m.find()) {
                return null;
            }
        }
        try {
            return LocalDate.of(Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)), Integer.parseInt(m.group(3)));
        } catch (DateTimeException e) {
            return null;
        }
    }

    static BigDecimal parseAmount(String value) {
        String v = value.replaceAll("[,\\s원₩]", "");
        if (v.startsWith("(") && v.endsWith(")")) {
            v = "-" + v.substring(1, v.length() - 1);
        }
        if (v.isEmpty()) {
            return null;
        }
        try {
            return new BigDecimal(v).setScale(2, RoundingMode.HALF_UP);
        } catch (NumberFormatException e) {
            return null;
        }
    }
}

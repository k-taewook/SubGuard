package com.subguard.backend.transaction;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class CsvParsingTest {

    private static byte[] sample(String name) throws IOException {
        try (InputStream in = CsvParsingTest.class.getResourceAsStream("/transactions/" + name)) {
            assertNotNull(in, name);
            return in.readAllBytes();
        }
    }

    private static CsvTransactionParser.ParsedTransaction tx(String date, String merchant, String amount) {
        return new CsvTransactionParser.ParsedTransaction(LocalDate.parse(date), merchant,
                new BigDecimal(amount).setScale(2));
    }

    @Test
    void parsesEucKrBankStatementWithPreambleAndSkipsDeposits() throws IOException {
        CsvTransactionParser.ParseResult result = CsvTransactionParser.parse(sample("bank_sample_euckr.csv"));

        assertEquals("EUC-KR", result.encoding());
        assertEquals("거래일시", result.dateColumn());
        assertEquals("기재내용", result.merchantColumn());
        assertEquals("출금액", result.amountColumn());
        assertEquals(17, result.transactions().size());
        assertEquals(4, result.skipped()); // 급여 입금 3건 + 합계 줄
        assertEquals(tx("2026-07-03", "넷플릭스", "17000"), result.transactions().get(0));
        // 기재내용이 비어 있으면 적요로 대신한다
        assertTrue(result.transactions().contains(tx("2026-07-20", "ATM출금", "50000")));
    }

    @Test
    void parsesUtf8BomCardStatementAndSkipsCancellations() throws IOException {
        CsvTransactionParser.ParseResult result = CsvTransactionParser.parse(sample("card_sample_utf8.csv"));

        assertEquals("UTF-8", result.encoding());
        assertEquals("이용일자", result.dateColumn());
        assertEquals("이용가맹점", result.merchantColumn());
        assertEquals("이용금액", result.amountColumn());
        assertEquals(9, result.transactions().size());
        assertEquals(1, result.skipped());
        assertEquals(tx("2026-07-21", "OPENAI *CHATGPT SUBSCR", "29000"), result.transactions().get(1));
    }

    @Test
    void rejectsFileWithoutTransactionColumns() {
        byte[] bytes = "이름,전화번호\n홍길동,010-0000-0000\n".getBytes(StandardCharsets.UTF_8);
        assertThrows(CsvFormatException.class, () -> CsvTransactionParser.parse(bytes));
        assertThrows(CsvFormatException.class, () -> CsvTransactionParser.parse(new byte[0]));
    }

    @Test
    void parsesCommonDateAndAmountNotations() {
        LocalDate expected = LocalDate.of(2026, 9, 5);
        assertEquals(expected, CsvTransactionParser.parseDate("2026.09.05 13:22:11"));
        assertEquals(expected, CsvTransactionParser.parseDate("2026-9-5"));
        assertEquals(expected, CsvTransactionParser.parseDate("2026/09/05"));
        assertEquals(expected, CsvTransactionParser.parseDate("2026년 9월 5일"));
        assertEquals(expected, CsvTransactionParser.parseDate("20260905"));
        assertNull(CsvTransactionParser.parseDate("합계"));
        assertNull(CsvTransactionParser.parseDate("2026.13.40"));

        assertEquals(new BigDecimal("17000.00"), CsvTransactionParser.parseAmount("17,000원"));
        assertEquals(new BigDecimal("-3200.00"), CsvTransactionParser.parseAmount("(3,200)"));
        assertNull(CsvTransactionParser.parseAmount(""));
        assertNull(CsvTransactionParser.parseAmount("일시불"));
    }

    @Test
    void readsQuotedFieldsWithCommasAndQuotes() {
        List<List<String>> rows = CsvTransactionParser.readRows("a,\"1,000\",\"say \"\"hi\"\"\"\r\nb,2,3");
        assertEquals(List.of(List.of("a", "1,000", "say \"hi\""), List.of("b", "2", "3")), rows);
    }

    @Test
    void savesOnlyRowsNotAlreadyStoredCountingDuplicates() {
        var coffee = tx("2026-07-12", "스타벅스", "4500");
        var netflix = tx("2026-07-03", "넷플릭스", "17000");

        // 같은 파일을 다시 올리면 새로 저장할 것이 없다
        assertEquals(List.of(), TransactionImportService.newOnly(
                List.of(coffee, coffee, netflix), List.of(netflix, coffee, coffee)));
        // 같은 날 같은 결제가 하나만 저장돼 있으면 나머지 한 건만 새로 저장한다
        assertEquals(List.of(coffee), TransactionImportService.newOnly(
                List.of(coffee, coffee, netflix), List.of(coffee, netflix)));
    }
}

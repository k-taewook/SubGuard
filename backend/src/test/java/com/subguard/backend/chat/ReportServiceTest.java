package com.subguard.backend.chat;

import com.subguard.backend.subscription.SpendingService.CategoryTotal;
import com.subguard.backend.subscription.SpendingService.MonthTotal;
import com.subguard.backend.subscription.SpendingService.ServiceTotal;
import com.subguard.backend.subscription.SpendingService.Spending;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

// LLM에 넘기는 지출 데이터 글이 숫자를 빠짐없이 담는지 확인한다
class ReportServiceTest {

    @Test
    void describesMonthsCategoriesAndServices() {
        YearMonth now = YearMonth.of(2026, 11);
        Spending spending = new Spending(now.minusMonths(1), now,
                List.of(new MonthTotal(now.minusMonths(1), new BigDecimal("17000"), BigDecimal.ZERO, false, Map.of()),
                        new MonthTotal(now, new BigDecimal("26900"), new BigDecimal("9900"), true, Map.of())),
                List.of(new CategoryTotal("영상", new BigDecimal("43900"), 100.0,
                        List.of(new ServiceTotal("넷플릭스", new BigDecimal("43900"), 3)))),
                new BigDecimal("43900"), new BigDecimal("7317"), 1, Map.of(), Map.of(), null);

        String text = ReportService.describe(spending);

        assertThat(text)
                .contains("2026-10 ~ 2026-11")
                .contains("6개월 합계: 43,900원")
                .contains("2026-11: 26,900원 (이번 달, 이 중 아직 결제 전 예정 9,900원)")
                .contains("영상: 43,900원 (100.0%)")
                .contains("넷플릭스: 43,900원, 결제 3회")
                .contains("금액을 모르는 결제 1건");
    }
}

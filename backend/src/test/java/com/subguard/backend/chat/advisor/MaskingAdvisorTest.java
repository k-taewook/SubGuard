package com.subguard.backend.chat.advisor;

import com.subguard.backend.chat.advisor.MaskingAdvisor.Masked;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

// 카드·계좌·전화·주민번호는 가리고, 날짜·금액·짧은 숫자는 그대로 두는지 확인한다(모두 가짜 번호)
class MaskingAdvisorTest {

    @Test
    void masksCardNumbersInSeveralFormats() {
        Masked m = MaskingAdvisor.mask("1234-5678-9012-3456 카드랑 1234 5678 9012 3456, 1234567890123456");

        assertThat(m.text()).isEqualTo("[카드번호] 카드랑 [카드번호], [카드번호]");
        assertThat(m.counts()).containsEntry("카드번호", 3);
    }

    @Test
    void masksAccountPhoneAndResidentNumbers() {
        Masked m = MaskingAdvisor.mask("계좌 110-123-456789, 전화 010-1234-5678, 주민 900101-1234567, 계좌 1002345678901");

        assertThat(m.text()).isEqualTo("계좌 [계좌번호], 전화 [전화번호], 주민 [주민등록번호], 계좌 [계좌번호]");
        assertThat(m.counts()).containsEntry("계좌번호", 2).containsEntry("전화번호", 1).containsEntry("주민등록번호", 1);
    }

    @Test
    void keepsDatesAmountsAndShortNumbers() {
        String text = "2026-11-11에 17,000원, 넷플릭스 9900원 매달 15일, 주문번호 12345";

        Masked m = MaskingAdvisor.mask(text);

        assertThat(m.text()).isEqualTo(text);
        assertThat(m.changed()).isFalse();
    }
}

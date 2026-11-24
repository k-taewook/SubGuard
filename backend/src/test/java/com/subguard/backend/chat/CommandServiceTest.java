package com.subguard.backend.chat;

import com.subguard.backend.chat.CommandService.CommandException;
import com.subguard.backend.chat.SubscriptionCommand.Action;
import com.subguard.backend.chat.SubscriptionCommand.Cycle;
import com.subguard.backend.domain.Subscription;
import com.subguard.backend.domain.User;
import com.subguard.backend.subscription.SubscriptionCandidateService;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.model.ChatModel;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

// 확인 카드의 명령을 실행할 때: 새 구독은 직접 등록으로, 금액 변경·숨김은 내 구독 이름에 맞춰 저장한다
class CommandServiceTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 11, 24);

    private final SubscriptionCandidateService candidateService = mock(SubscriptionCandidateService.class);
    private final User user = new User();
    private final CommandService service = new CommandService(ChatClient.builder(mock(ChatModel.class)).build(),
            candidateService);

    private void myCandidates() {
        when(candidateService.candidates(user)).thenReturn(new SubscriptionCandidateService.Result(
                List.of(ChatTestData.candidate("YouTube Premium", "영상", "14900", null)), List.of(), List.of(),
                Map.of(), List.of()));
    }

    @Test
    void firstBillingDateIsThisMonthOrNextAndClampsToMonthEnd() {
        assertThat(CommandService.firstBillingOn(30, TODAY)).isEqualTo(LocalDate.of(2026, 11, 30));
        assertThat(CommandService.firstBillingOn(24, TODAY)).isEqualTo(TODAY);
        assertThat(CommandService.firstBillingOn(15, TODAY)).isEqualTo(LocalDate.of(2026, 12, 15));
        assertThat(CommandService.firstBillingOn(31, LocalDate.of(2027, 2, 10))).isEqualTo(LocalDate.of(2027, 2, 28));
        assertThat(CommandService.firstBillingOn(null, TODAY)).isEqualTo(TODAY);
    }

    @Test
    void addRegistersLikeCalendar() {
        when(candidateService.register(eq(user), isNull(), eq("넷플릭스"), any(), any(), any(), isNull())).thenReturn("Netflix");

        String answer = service.apply(user, new SubscriptionCommand(Action.ADD, "넷플릭스", new BigDecimal("9900"),
                "KRW", Cycle.MONTHLY, 15), TODAY);

        verify(candidateService).register(user, null, "넷플릭스", new BigDecimal("9900"),
                Subscription.BillingCycle.MONTHLY, LocalDate.of(2026, 12, 15), null);
        assertThat(answer).contains("Netflix을(를) 매월 9,900원으로 등록했어요").contains("2026-12-15");
    }

    @Test
    void addNeedsWonAmount() {
        assertThatThrownBy(() -> service.apply(user, new SubscriptionCommand(Action.ADD, "ChatGPT",
                new BigDecimal("20"), "USD", Cycle.MONTHLY, 5), TODAY))
                .isInstanceOf(CommandException.class).hasMessageContaining("원화");
        assertThatThrownBy(() -> service.apply(user, new SubscriptionCommand(Action.ADD, "ChatGPT",
                null, null, null, null), TODAY))
                .isInstanceOf(CommandException.class).hasMessageContaining("금액");
        verifyNoMoreInteractions(candidateService);
    }

    @Test
    void changeAmountUsesMySubscriptionName() {
        myCandidates();

        String answer = service.apply(user, new SubscriptionCommand(Action.CHANGE_AMOUNT, "youtube premium",
                new BigDecimal("13900"), "KRW", null, null), TODAY);

        verify(candidateService).setAmount(user, "YouTube Premium", new BigDecimal("13900"));
        assertThat(answer).isEqualTo("YouTube Premium 금액을 13,900원으로 바꿨어요.");
    }

    @Test
    void unknownSubscriptionCannotBeChanged() {
        myCandidates();

        assertThatThrownBy(() -> service.apply(user, new SubscriptionCommand(Action.HIDE, "왓챠", null, null, null,
                null), TODAY))
                .isInstanceOf(CommandException.class).hasMessageContaining("찾지 못했어요");
    }
}

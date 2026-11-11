package com.subguard.backend.chat;

import com.subguard.backend.chat.CommandService.ChatReply;
import com.subguard.backend.chat.CommandService.CommandException;
import com.subguard.backend.chat.SubscriptionCommand.Action;
import com.subguard.backend.chat.SubscriptionCommand.Cycle;
import com.subguard.backend.domain.User;
import com.subguard.backend.subscription.SubscriptionCandidateService;
import com.subguard.backend.subscription.SubscriptionCandidateService.Candidate;
import com.subguard.backend.subscription.SubscriptionCandidateService.Payment;
import com.subguard.backend.subscription.SubscriptionCandidateService.Source;
import com.subguard.backend.subscription.SubscriptionCandidateService.Status;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

// 가짜 ChatModel이 돌려준 JSON이 SubscriptionCommand로 바뀌고, 명령 종류에 따라 알맞게 처리되는지 확인한다
class CommandServiceTest {

    private final ChatModel chatModel = mock(ChatModel.class);
    private final ChatService chatService = mock(ChatService.class);
    private final SubscriptionCandidateService candidateService = mock(SubscriptionCandidateService.class);
    private final User user = new User();

    private static Candidate candidate(String name) {
        Payment p1 = new Payment(LocalDate.of(2026, 10, 3), new BigDecimal("10900"), "KRW", Source.CSV, "CSV");
        Payment p2 = new Payment(LocalDate.of(2026, 9, 3), new BigDecimal("10900"), "KRW", Source.CSV, "CSV");
        return new Candidate(name, "음악", Status.ACTIVE, null, new BigDecimal("10900"), false, "KRW",
                p1.date(), LocalDate.of(2026, 11, 3), false, null, null, 90, List.of(), List.of(Source.CSV), 2,
                List.of(name), "MONTHLY", 30.0, new BigDecimal("10900"), List.of(p1, p2), List.of(p1, p2), List.of(),
                List.of(), true);
    }

    private CommandService service(String... answers) {
        when(chatModel.getOptions()).thenReturn(ChatOptions.builder().build());
        if (answers.length > 0) {
            var stub = when(chatModel.call(any(Prompt.class)));
            for (String a : answers) {
                stub = stub.thenReturn(new ChatResponse(List.of(new Generation(new AssistantMessage(a)))));
            }
        }
        when(candidateService.candidates(user)).thenReturn(new SubscriptionCandidateService.Result(
                List.of(candidate("Spotify"), candidate("YouTube Premium")), List.of(), List.of(), Map.of(), List.of()));
        return new CommandService(ChatClient.builder(chatModel), chatService, candidateService);
    }

    @Test
    void parsesSentenceIntoCommandWithFewShotPrompt() {
        CommandService service = service("""
                {"action":"ADD","serviceName":"넷플릭스","amount":9900,"currency":"KRW","cycle":"MONTHLY","billingDay":15}""");

        ChatReply reply = service.handle(user, "넷플릭스 9900원 매달 15일에 추가해줘");

        assertThat(reply.command()).isEqualTo(new SubscriptionCommand(Action.ADD, "넷플릭스", new BigDecimal("9900"),
                "KRW", Cycle.MONTHLY, 15));
        ArgumentCaptor<Prompt> captor = ArgumentCaptor.forClass(Prompt.class);
        verify(chatModel).call(captor.capture());
        String system = captor.getValue().getInstructions().get(0).getText();
        assertThat(system).contains("예시1:").contains("Spotify, YouTube Premium");
        verifyNoInteractions(chatService);
    }

    @Test
    void questionGoesToNormalChat() {
        CommandService service = service("""
                {"action":"QUESTION","serviceName":null,"amount":null,"currency":null,"cycle":null,"billingDay":null}""");
        when(chatService.chat("SubGuard가 뭐야?")).thenReturn("구독 관리 서비스예요.");

        ChatReply reply = service.handle(user, "SubGuard가 뭐야?");

        assertThat(reply.answer()).isEqualTo("구독 관리 서비스예요.");
        assertThat(reply.command()).isNull();
    }

    @Test
    void adviceAsksForBackgroundFirstThenAnswers() {
        CommandService service = service("""
                {"action":"ADVICE","serviceName":"Spotify","amount":null,"currency":null,"cycle":null,"billingDay":null}""",
                "- 사용 빈도\n- 대체 서비스", "한 달에 몇 번 들었는지 확인해 보세요.");

        ChatReply reply = service.handle(user, "스포티파이 계속 쓸까?");

        assertThat(reply.background()).isEqualTo("- 사용 빈도\n- 대체 서비스");
        assertThat(reply.answer()).isEqualTo("한 달에 몇 번 들었는지 확인해 보세요.");
        ArgumentCaptor<Prompt> captor = ArgumentCaptor.forClass(Prompt.class);
        verify(chatModel, times(3)).call(captor.capture());
        // 2단계 질문에 1단계 기준과 내 결제 데이터가 함께 들어간다
        assertThat(captor.getAllValues().get(2).getContents())
                .contains("- 사용 빈도").contains("Spotify (음악)").contains("결제 2회").contains("지금까지 낸 금액 21,800");
    }

    @Test
    void applyChangesAmountUsingMyListName() {
        CommandService service = service();

        String answer = service.apply(user, new SubscriptionCommand(Action.CHANGE_AMOUNT, "youtube premium",
                new BigDecimal("13900"), "KRW", null, null));

        verify(candidateService).setAmount(user, "YouTube Premium", new BigDecimal("13900"));
        assertThat(answer).isEqualTo("YouTube Premium 금액을 13,900원으로 바꿨어요.");
    }

    @Test
    void applyRejectsAddAndUnknownService() {
        CommandService service = service();

        assertThatThrownBy(() -> service.apply(user,
                new SubscriptionCommand(Action.ADD, "넷플릭스", new BigDecimal("9900"), "KRW", Cycle.MONTHLY, 15)))
                .isInstanceOf(CommandException.class).hasMessageContaining("12주차");
        assertThatThrownBy(() -> service.apply(user,
                new SubscriptionCommand(Action.HIDE, "왓챠", null, null, null, null)))
                .isInstanceOf(CommandException.class).hasMessageContaining("찾지 못했어요");
        verify(candidateService, never()).setHidden(any(), any(), org.mockito.ArgumentMatchers.anyBoolean());
    }
}

package com.subguard.backend.chat;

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
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.ai.vectorstore.filter.FilterExpressionTextParser;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

// 벡터 DB에 넣는 결제 문서, 검색 필터, 검색 결과가 프롬프트에 들어가는지를 가짜 VectorStore·ChatModel로 확인한다
class RagServiceTest {

    private final VectorStore vectorStore = mock(VectorStore.class);
    private final ChatModel chatModel = mock(ChatModel.class);
    private final SubscriptionCandidateService candidateService = mock(SubscriptionCandidateService.class);
    private final User user = new User();

    RagServiceTest() {
        user.setId(12L);
    }

    private static Candidate netflix() {
        Payment oct = new Payment(LocalDate.of(2026, 10, 3), new BigDecimal("17000"), "KRW", Source.CSV, "CSV");
        Payment sep = new Payment(LocalDate.of(2026, 9, 3), new BigDecimal("17000"), "KRW", Source.CSV, "CSV");
        return new Candidate("Netflix", "영상", Status.ACTIVE, null, new BigDecimal("17000"), false, "KRW",
                oct.date(), LocalDate.of(2026, 11, 3), false, null, null, 90, List.of(), List.of(Source.CSV), 2,
                List.of("NETFLIX.COM"), "MONTHLY", 30.0, new BigDecimal("17000"), List.of(oct, sep), List.of(oct, sep),
                List.of(), List.of(), true);
    }

    private RagService service() {
        when(chatModel.getOptions()).thenReturn(ChatOptions.builder().build());
        when(chatModel.call(any(Prompt.class)))
                .thenReturn(new ChatResponse(List.of(new Generation(new AssistantMessage("계정 > 멤버십 취소예요.")))));
        return new RagService(vectorStore, ChatClient.builder(chatModel), candidateService);
    }

    @Test
    void paymentDocumentsPerSubscriptionAndMonthWithUserMetadata() {
        List<Document> docs = RagService.paymentDocuments(12L, List.of(netflix()));

        assertThat(docs).hasSize(3);
        assertThat(docs.get(0).getText())
                .contains("내 구독 Netflix (영상)").contains("17,000원").contains("결제 2회")
                .contains("2026-10-03 17,000원");
        assertThat(docs.get(0).getMetadata()).containsEntry("type", "payment").containsEntry("userId", "12");
        assertThat(docs.get(1).getText()).startsWith("2026년 9월(2026-09)에 결제한 내 구독: Netflix 17,000원");
        assertThat(docs.get(2).getMetadata()).containsEntry("yearMonth", "2026-10");
        // 같은 구독은 다시 넣어도 같은 ID(덮어쓰기)
        assertThat(RagService.paymentDocuments(12L, List.of(netflix())).get(0).getId()).isEqualTo(docs.get(0).getId());
    }

    @Test
    void filterIsValidAndLimitsPaymentsToMe() {
        String filter = RagService.filterFor(12L);

        assertThat(new FilterExpressionTextParser().parse(filter)).isNotNull();
        assertThat(filter).isEqualTo("type == 'guide' || (type == 'payment' && userId == '12')");
    }

    @Test
    void askSearchesWithFilterAndPutsFoundTextIntoPrompt() {
        Document guide = Document.builder().text("넷플릭스 해지 방법: 계정 > 멤버십 취소")
                .metadata(Map.<String, Object>of("type", "guide", "service", "Netflix")).score(0.71).build();
        when(vectorStore.similaritySearch(any(SearchRequest.class))).thenReturn(List.of(guide));
        RagService service = service();

        RagService.RagAnswer answer = service.ask(user, "넷플릭스 해지 어떻게 해?");

        assertThat(answer.answer()).isEqualTo("계정 > 멤버십 취소예요.");
        assertThat(answer.sources()).containsExactly(
                new RagService.Source("guide", "Netflix", "넷플릭스 해지 방법: 계정 > 멤버십 취소", 0.71));
        ArgumentCaptor<SearchRequest> search = ArgumentCaptor.forClass(SearchRequest.class);
        verify(vectorStore).similaritySearch(search.capture());
        assertThat(search.getValue().getTopK()).isEqualTo(RagService.TOP_K);
        assertThat(search.getValue().getSimilarityThreshold()).isEqualTo(RagService.THRESHOLD);
        assertThat(search.getValue().getFilterExpression()).isNotNull();
        ArgumentCaptor<Prompt> prompt = ArgumentCaptor.forClass(Prompt.class);
        verify(chatModel).call(prompt.capture());
        assertThat(prompt.getValue().getInstructions().get(0).getText())
                .startsWith("오늘 날짜: ")
                .contains("[참고 자료]").contains("- 넷플릭스 해지 방법: 계정 > 멤버십 취소");
    }

    @Test
    void indexReplacesMyPaymentDocuments() {
        when(candidateService.candidates(user)).thenReturn(
                new SubscriptionCandidateService.Result(List.of(netflix()), List.of(), List.of(), Map.of(), List.of()));
        RagService service = service();

        RagService.IndexResult result = service.index(user);

        assertThat(result.payments()).isEqualTo(3);
        assertThat(result.guides()).isEqualTo(CancelGuides.documents().size());
        var order = inOrder(vectorStore);
        order.verify(vectorStore).add(anyList());
        order.verify(vectorStore).delete("type == 'payment' && userId == '12'");
        order.verify(vectorStore).add(anyList());
    }

    @Test
    void vectorFailuresBecomeVectorUnavailable() {
        doThrow(new IllegalStateException("connection refused")).when(vectorStore).similaritySearch(any(SearchRequest.class));
        RagService service = service();

        assertThatThrownBy(() -> service.ask(user, "아무거나"))
                .isInstanceOf(RagService.VectorUnavailableException.class);
    }
}

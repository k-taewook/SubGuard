package com.subguard.backend.chat;

import com.subguard.backend.domain.User;
import org.junit.jupiter.api.Test;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

// 가짜 VectorStore로: 내 결제 문서 만들기, 다른 사용자 문서 제외 필터, 바뀐 때만 다시 넣기, 꺼져 있을 때 안내
class RagServiceTest {

    private final VectorStore vectorStore = mock(VectorStore.class);
    private final RagService service = new RagService(vectorStore);
    private final User user = new User();

    RagServiceTest() {
        user.setId(7L);
    }

    @Test
    void paymentDocumentsPerSubscriptionAndMonthWithOwner() {
        List<Document> docs = RagService.paymentDocuments(7L,
                List.of(ChatTestData.candidate("Netflix", "영상", "13500", null)));

        assertThat(docs).hasSize(3);
        assertThat(docs.get(0).getText()).startsWith("내 구독 Netflix (영상)").contains("2026-11-03 13,500원");
        assertThat(docs.get(0).getMetadata()).containsEntry("type", "payment").containsEntry("userId", "7");
        assertThat(docs).extracting(Document::getText).anyMatch(t -> t.startsWith("2026년 10월(2026-10)에 결제한 내 구독"));
        assertThat(RagService.filterFor(7L)).isEqualTo("type == 'guide' || (type == 'payment' && userId == '7')");
    }

    @Test
    void indexesGuidesOnceAndPaymentsOnlyWhenChanged() {
        when(vectorStore.similaritySearch(any(SearchRequest.class))).thenReturn(List.of(
                Document.builder().text("넷플릭스 해지 방법").metadata(Map.of("type", "guide", "service", "Netflix"))
                        .score(0.8).build()));
        var netflix = List.of(ChatTestData.candidate("Netflix", "영상", "13500", null));

        RagService.Found first = service.search(user, "넷플릭스 해지 어떻게 해?", netflix, true);
        service.search(user, "다시 물어볼게", netflix, true);
        service.search(user, "가격 바뀌었어", List.of(ChatTestData.candidate("Netflix", "영상", "17000", null)), true);

        assertThat(first.available()).isTrue();
        assertThat(first.sources()).extracting(RagService.Source::type).containsExactly("guide");
        // 해지 안내 1번 + 결제 문서 2번(처음, 금액이 바뀐 뒤)
        verify(vectorStore, times(3)).add(anyList());
        verify(vectorStore, times(2)).delete("type == 'payment' && userId == '7'");
    }

    @Test
    void doesNotTouchPaymentDocumentsWhenMyDataIsUnavailable() {
        when(vectorStore.similaritySearch(any(SearchRequest.class))).thenReturn(List.of());

        service.search(user, "이번 달 얼마?", List.of(), false);

        verify(vectorStore, never()).delete(anyString());
    }

    @Test
    void vectorFailureMeansUnavailableNotError() {
        doThrow(new IllegalStateException("connection refused")).when(vectorStore).add(anyList());

        RagService.Found found = service.search(user, "해지 방법", List.of(), true);

        assertThat(found.available()).isFalse();
        assertThat(RagService.references(found)).contains("pgvector·Ollama가 꺼져 있음");
    }
}

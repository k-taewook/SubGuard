package com.subguard.backend.chat;

import com.subguard.backend.domain.User;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.stereotype.Service;

// AI 챗봇 응답 생성(Spring AI 수업 1주차: ChatClient, 3주차: PromptTemplate으로 말투·내 데이터·해지 메일 프롬프트 만들기)
@Service
public class ChatService {

    // 메일 템플릿이 이름 자리에 쓰는 표시. 이름은 LLM(외부 Groq)에 보내지 않고 답을 받은 뒤 여기서 채운다
    static final String NAME_PLACEHOLDER = "[이름]";

    private final ChatClient chatClient;
    private final MyDataService myDataService;

    public ChatService(ChatClient.Builder chatClientBuilder, MyDataService myDataService) {
        this.chatClient = chatClientBuilder.build();
        this.myDataService = myDataService;
    }

    public String chat(User user, Persona persona, String message) {
        return chatClient.prompt()
                .messages(ChatPrompts.chatSystem(persona, myDataService.describe(user)))
                .user(message)
                .call()
                .content();
    }

    public String cancelMail(User user, String serviceName, String reason, String language) {
        String draft = chatClient.prompt()
                .messages(ChatPrompts.CANCEL_MAIL_SYSTEM.createMessage(),
                        ChatPrompts.cancelMailUser(serviceName, reason,
                                myDataService.lastPayment(user, serviceName), language))
                .call()
                .content();
        return fillName(draft, user.getName());
    }

    static String fillName(String draft, String name) {
        if (draft == null) return "";
        return draft.replace(NAME_PLACEHOLDER, name == null || name.isBlank() ? "고객" : name);
    }
}

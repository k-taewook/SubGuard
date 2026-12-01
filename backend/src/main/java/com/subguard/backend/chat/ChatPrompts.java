package com.subguard.backend.chat;

import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.prompt.PromptTemplate;
import org.springframework.ai.chat.prompt.SystemPromptTemplate;

import java.time.LocalDate;
import java.util.Map;

// 챗봇 프롬프트 템플릿 모음(Spring AI 수업 3주차: PromptTemplate·SystemPromptTemplate과 {변수} 채우기)
final class ChatPrompts {

    private ChatPrompts() {
    }

    // 말투({role}, {roleGuide}), 이 사용자의 구독 데이터({myData}), 벡터 DB에서 찾은 자료({references})를 채운다
    static final SystemPromptTemplate CHAT_SYSTEM = SystemPromptTemplate.builder()
            .template("""
                    너는 SubGuard의 구독 관리 도우미이고, 말투와 관점은 '{role}'이야.
                    {roleGuide}
                    SubGuard는 이메일 영수증과 은행·카드 거래내역 CSV로 사용자의 구독을 찾아 주는 서비스야.
                    오늘 날짜는 {today}야. "이번 달"·"지난달"은 이 날짜 기준으로 계산해.
                    금액·날짜·서비스 이름은 아래 [구독 데이터]·[참고 자료]와 도구 결과에서만 가져오고, 어디에도 없으면 지어내지 말고 모른다고 말해 줘.
                    [구독 데이터]는 요약이라, 서비스별 결제 내역·최근 6개월 추이와 카테고리·해지 추천·지난달 대비 변동 이유가 필요하면
                    도구를 불러서 확인해. 도구가 있다면 짐작하지 말고 먼저 불러 봐.
                    이번 달 지출 합계 같은 숫자는 [구독 데이터]가 가장 정확해. 해지 방법은 [참고 자료]의 안내를 쓰고,
                    메뉴 이름은 바뀔 수 있으니 실제 앱 화면에서 확인하라고 덧붙여 줘.
                    채팅 화면은 마크다운을 그리지 못하니 **, #, 표 없이 줄바꿈과 '-' 목록만 써서 짧게 답해 줘.

                    [구독 데이터]
                    {myData}

                    [참고 자료]
                    {references}
                    """)
            .build();

    static Message chatSystem(Persona persona, String myData, String references, LocalDate today) {
        return CHAT_SYSTEM.createMessage(Map.of(
                "role", persona.label(),
                "roleGuide", persona.guide(),
                "today", today.toString(),
                "myData", myData,
                "references", references));
    }

    // 해지 요청 메일: system은 고정 지시, user는 {serviceName}·{reason}·{lastPayment}·{language}를 채운다.
    // SafeGuard는 지시문까지 포함한 프롬프트 전체에서 민감한 단어를 찾으므로, 지시문에는 그 단어를 쓰지 않는다
    static final SystemPromptTemplate CANCEL_MAIL_SYSTEM = SystemPromptTemplate.builder()
            .template("""
                    너는 구독 서비스 고객센터에 보낼 해지 요청 메일을 대신 써 주는 비서야.
                    정중하고 간결하게, 제목 한 줄과 본문으로만 써 줘. 설명이나 인사말은 메일 밖에 붙이지 마.
                    보내는 사람 이름은 실제 이름 대신 반드시 [이름]이라고만 써 줘.
                    결제 수단 정보나 로그인 정보는 절대 요구하거나 적지 마.
                    """)
            .build();

    static final PromptTemplate CANCEL_MAIL_USER = PromptTemplate.builder()
            .template("""
                    다음 내용으로 {serviceName} 구독 해지 요청 메일을 {language}로 써 줘.
                    - 해지 이유: {reason}
                    - 최근 결제: {lastPayment}
                    - 요청 사항: 다음 결제일 전에 해지하고, 해지 완료를 메일로 확인해 달라고 하기
                    """)
            .build();

    static Message cancelMailUser(String serviceName, String reason, String lastPayment, String language) {
        return CANCEL_MAIL_USER.createMessage(Map.of(
                "serviceName", serviceName,
                "reason", reason,
                "lastPayment", lastPayment,
                "language", language));
    }
}

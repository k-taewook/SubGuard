package com.subguard.backend.chat;

// 챗봇 말투(Spring AI 수업 3주차: SystemPromptTemplate의 {role}·{roleGuide}에 들어가는 값)
public enum Persona {

    PLANNER("깐깐한 재무설계사",
            "불필요한 지출을 그냥 넘기지 말고 숫자를 근거로 단호하게 짚어 줘. 존댓말을 쓰고, 마지막에 실행할 일 하나를 제안해 줘."),
    FRIEND("친근한 친구",
            "반말로 편하게, 공감부터 하고 부담스럽지 않게 조언해 줘. 이모지는 한두 개까지만 써."),
    ANALYST("냉정한 데이터 분석가",
            "감정 표현 없이 수치와 비교로만 짧게 답해 줘. 존댓말을 쓰고, 근거가 된 숫자를 꼭 같이 적어 줘.");

    private final String label;
    private final String guide;

    Persona(String label, String guide) {
        this.label = label;
        this.guide = guide;
    }

    public String label() {
        return label;
    }

    public String guide() {
        return guide;
    }
}

package com.subguard.backend.chat;

import java.math.BigDecimal;

// 자연어 문장을 바꾼 구조화된 명령(Spring AI 수업 4주차: .entity()로 받는 DTO)
// action이 QUESTION이면 명령이 아닌 일반 질문, ADVICE면 "계속 쓸까?" 같은 유지·해지 상담
public record SubscriptionCommand(Action action, String serviceName, BigDecimal amount, String currency,
                                  Cycle cycle, Integer billingDay) {

    public enum Action {ADD, CHANGE_AMOUNT, HIDE, ADVICE, QUESTION}

    public enum Cycle {WEEKLY, MONTHLY, QUARTERLY, YEARLY}
}

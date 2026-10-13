package com.subguard.backend.ai;

// AI 서비스(FastAPI)에 연결하지 못했을 때. 코드 버그가 아니라 서비스 미기동·네트워크 문제임을 구분하기 위한 예외
public class AiServiceUnavailableException extends RuntimeException {

    public AiServiceUnavailableException(Throwable cause) {
        super("AI 서비스에 연결하지 못했습니다.", cause);
    }
}

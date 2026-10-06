package com.subguard.backend.transaction;

// 거래내역 CSV를 읽을 수 없을 때 사용자에게 보여줄 안내 문구를 담는 예외
public class CsvFormatException extends RuntimeException {

    public CsvFormatException(String message) {
        super(message);
    }
}

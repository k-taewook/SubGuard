package com.subguard.backend.mail;

import org.springframework.http.HttpStatus;

public class MailSyncException extends RuntimeException {

    private final HttpStatus status;

    public MailSyncException(HttpStatus status, String message) {
        super(message);
        this.status = status;
    }

    public MailSyncException(HttpStatus status, String message, Throwable cause) {
        super(message, cause);
        this.status = status;
    }

    public HttpStatus getStatus() {
        return status;
    }
}

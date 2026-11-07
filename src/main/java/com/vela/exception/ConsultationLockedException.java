package com.vela.exception;

/** A signed consultation was about to be changed, or signed twice. Returned as HTTP 409. */
public class ConsultationLockedException extends RuntimeException {
    public ConsultationLockedException(String message) {
        super(message);
    }
}

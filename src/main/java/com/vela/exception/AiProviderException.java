package com.vela.exception;

/** The AI provider (Gemini / OpenAI) is not configured, unreachable, or returned an error. */
public class AiProviderException extends RuntimeException {
    public AiProviderException(String message) {
        super(message);
    }
}

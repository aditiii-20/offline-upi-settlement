package com.offlineupi.common.json;

/** JSON could not be read or written. Never retryable. */
public class JsonException extends RuntimeException {
    public JsonException(String message, Throwable cause) {
        super(message, cause);
    }
}

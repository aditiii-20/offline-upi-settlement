package com.offlineupi.gateway.ingest;

public abstract class IngestException extends RuntimeException {

    protected IngestException(String message) {
        super(message);
    }

    /** 429: this bridge is sending faster than its share. */
    public static final class RateLimited extends IngestException {
        public RateLimited() {
            super("Bridge rate limit exceeded");
        }
    }

    /** 503: the gateway or Kafka cannot take more right now. Safe to retry; settlement is idempotent. */
    public static final class Overloaded extends IngestException {
        public Overloaded(String message) {
            super(message);
        }
    }

    /** 400. */
    public static final class BadRequest extends IngestException {
        public BadRequest(String message) {
            super(message);
        }
    }
}

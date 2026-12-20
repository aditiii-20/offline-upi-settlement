package com.offlineupi.settlement.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;

/** One Idempotency-Key and the response its first request produced. Inserted with persist, never merged. */
@Entity
@Table(name = "idempotency_keys")
public class IdempotencyRecord {

    @Id
    @Column(name = "idempotency_key")
    private String key;

    @Column(nullable = false)
    private String operation;

    @Column(name = "request_hash", nullable = false)
    private String requestHash;

    @Column(name = "response_json")
    private String responseJson;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected IdempotencyRecord() {
    }

    public IdempotencyRecord(String key, String operation, String requestHash, Instant createdAt) {
        this.key = key;
        this.operation = operation;
        this.requestHash = requestHash;
        this.createdAt = createdAt;
    }

    public void complete(String responseJson) {
        this.responseJson = responseJson;
    }

    public boolean matches(String operation, String requestHash) {
        return this.operation.equals(operation) && this.requestHash.equals(requestHash);
    }

    public String getKey() {
        return key;
    }

    public String getResponseJson() {
        return responseJson;
    }
}

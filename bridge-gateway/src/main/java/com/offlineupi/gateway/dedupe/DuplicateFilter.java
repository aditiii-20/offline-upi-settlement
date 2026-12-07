package com.offlineupi.gateway.dedupe;

/**
 * Fast-path filter for packets already accepted, so a packet carried by 50 bridges reaches Kafka about once.
 * It is an optimisation only: the settlement database is the real exactly-once guarantee.
 */
public interface DuplicateFilter {

    /** Returns true if this is the first time the hash is seen, and remembers it. */
    boolean markIfFirst(String packetHash);

    /** Undo a mark when the packet could not be handed to Kafka, so the bridge's retry is accepted. */
    void forget(String packetHash);
}

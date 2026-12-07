package com.offlineupi.gateway.dedupe;

import java.util.LinkedHashMap;
import java.util.Map;

/** Single-instance fallback (tests, local runs): a bounded LRU set of recent packet hashes. */
public class InMemoryDuplicateFilter implements DuplicateFilter {

    private final Map<String, Boolean> seen;

    public InMemoryDuplicateFilter(int capacity) {
        this.seen = new LinkedHashMap<>(1024, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<String, Boolean> eldest) {
                return size() > capacity;
            }
        };
    }

    @Override
    public synchronized boolean markIfFirst(String packetHash) {
        return seen.putIfAbsent(packetHash, Boolean.TRUE) == null;
    }

    @Override
    public synchronized void forget(String packetHash) {
        seen.remove(packetHash);
    }
}

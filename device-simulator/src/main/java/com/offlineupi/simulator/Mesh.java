package com.offlineupi.simulator;

import com.offlineupi.common.model.MeshPacket;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Store-and-forward gossip over a fixed topology, standing in for Bluetooth LE / Wi-Fi Direct links.
 * Each round every phone offers every packet it carries to its neighbours; TTL drops by one per hop.
 */
final class Mesh {

    private final Map<SimPhone, Set<SimPhone>> links = new HashMap<>();

    void link(SimPhone a, SimPhone b) {
        links.computeIfAbsent(a, k -> new LinkedHashSet<>()).add(b);
        links.computeIfAbsent(b, k -> new LinkedHashSet<>()).add(a);
    }

    /** Runs one gossip round and returns how many new packet copies were created. */
    int gossipRound() {
        record Delivery(SimPhone to, MeshPacket packet, int hops) {
        }
        List<Delivery> deliveries = new ArrayList<>();
        for (Map.Entry<SimPhone, Set<SimPhone>> node : links.entrySet()) {
            for (ApiClient.CarriedPacket carried : node.getKey().carried()) {
                MeshPacket packet = carried.packet();
                if (packet.ttl() <= 0) {
                    continue;
                }
                for (SimPhone neighbour : node.getValue()) {
                    deliveries.add(new Delivery(neighbour, packet.withTtl(packet.ttl() - 1), carried.hops() + 1));
                }
            }
        }
        int fresh = 0;
        for (Delivery delivery : deliveries) {
            if (delivery.to().receive(delivery.packet(), delivery.hops())) {
                fresh++;
            }
        }
        return fresh;
    }

    /** Gossips until nothing new spreads, or the round limit is hit. */
    int gossipUntilQuiet(int maxRounds) {
        int rounds = 0;
        while (rounds < maxRounds && gossipRound() > 0) {
            rounds++;
        }
        return rounds;
    }
}

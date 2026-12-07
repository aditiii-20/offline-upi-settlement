package com.offlineupi.simulator;

import static org.assertj.core.api.Assertions.assertThat;

import com.offlineupi.common.model.MeshPacket;
import java.util.List;
import org.junit.jupiter.api.Test;

class MeshTest {

    private static MeshPacket packet(String id, int ttl) {
        return new MeshPacket(id, "pk", ttl, 0, "AAAA");
    }

    @Test
    void packetsReachTheBridgeAlongTheShortestRoute() {
        SimPhone origin = new SimPhone("origin", "o", false);
        SimPhone a = new SimPhone("a", "a", false);
        SimPhone b = new SimPhone("b", "b", false);
        SimPhone bridge = new SimPhone("bridge", "x", true);
        Mesh mesh = new Mesh();
        mesh.link(origin, a);
        mesh.link(a, b);
        mesh.link(b, bridge);
        mesh.link(origin, bridge); // a direct short cut
        origin.receive(packet("p1", 6), 0);

        mesh.gossipUntilQuiet(10);

        assertThat(bridge.carried()).singleElement().extracting(ApiClient.CarriedPacket::hops).isEqualTo(1);
    }

    @Test
    void ttlStopsPacketsTravellingTooFar() {
        List<SimPhone> line = List.of(new SimPhone("0", "0", false), new SimPhone("1", "1", false),
                new SimPhone("2", "2", false), new SimPhone("3", "3", false));
        Mesh mesh = new Mesh();
        for (int i = 0; i < line.size() - 1; i++) {
            mesh.link(line.get(i), line.get(i + 1));
        }
        line.getFirst().receive(packet("p1", 2), 0);

        mesh.gossipUntilQuiet(10);

        assertThat(line.get(2).carried()).hasSize(1);
        assertThat(line.get(3).carried()).isEmpty();
    }
}

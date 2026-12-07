package com.offlineupi.gateway.config;

import java.time.Duration;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties("offlineupi.gateway")
public record GatewayProperties(
        @DefaultValue("redis") String dedupe,
        @DefaultValue("48h") Duration dedupeTtl,
        @DefaultValue("500") int maxBatchSize,
        @DefaultValue("4194304") int maxBodyBytes,
        @DefaultValue("8192") int maxPacketBytes,
        @DefaultValue("5m") Duration timestampSkew,
        @DefaultValue("10s") Duration publishTimeout,
        Map<String, String> bridges) {

    public GatewayProperties {
        bridges = bridges == null ? Map.of() : Map.copyOf(bridges);
    }
}

package com.offlineupi.settlement.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties("offlineupi")
public record OfflineUpiProperties(
        @DefaultValue Security security,
        @DefaultValue Vouchers vouchers,
        @DefaultValue Settlement settlement) {

    public record Security(
            @DefaultValue("ops") String opsUsername,
            @DefaultValue("ops-password") String opsPassword) {
    }

    public record Vouchers(
            @DefaultValue("72h") Duration validity,
            @DefaultValue("72h") Duration settlementGrace,
            @DefaultValue("200000") long maxVoucherPaise,
            @DefaultValue("500000") long maxOutstandingPaise,
            @DefaultValue("5m") Duration requestSkew) {
    }

    public record Settlement(
            @DefaultValue("7d") Duration maxPaymentAge,
            @DefaultValue("5m") Duration clockSkew) {
    }
}

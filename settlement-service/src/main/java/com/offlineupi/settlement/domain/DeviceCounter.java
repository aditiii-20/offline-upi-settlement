package com.offlineupi.settlement.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import java.io.Serializable;
import java.util.Objects;

/** Marks a device counter as spent. The composite primary key makes reuse impossible even under races. */
@Entity
@Table(name = "device_counters")
@IdClass(DeviceCounter.Key.class)
public class DeviceCounter {

    @Id
    @Column(name = "device_id")
    private String deviceId;

    @Id
    @Column(name = "counter")
    private long counter;

    @Column(name = "payment_id", nullable = false)
    private String paymentId;

    protected DeviceCounter() {
    }

    public DeviceCounter(String deviceId, long counter, String paymentId) {
        this.deviceId = deviceId;
        this.counter = counter;
        this.paymentId = paymentId;
    }

    public String getPaymentId() {
        return paymentId;
    }

    public static class Key implements Serializable {
        private String deviceId;
        private long counter;

        public Key() {
        }

        public Key(String deviceId, long counter) {
            this.deviceId = deviceId;
            this.counter = counter;
        }

        @Override
        public boolean equals(Object o) {
            return o instanceof Key other && counter == other.counter && Objects.equals(deviceId, other.deviceId);
        }

        @Override
        public int hashCode() {
            return Objects.hash(deviceId, counter);
        }
    }
}

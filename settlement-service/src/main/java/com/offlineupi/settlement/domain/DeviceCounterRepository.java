package com.offlineupi.settlement.domain;

import org.springframework.data.jpa.repository.JpaRepository;

public interface DeviceCounterRepository extends JpaRepository<DeviceCounter, DeviceCounter.Key> {
}

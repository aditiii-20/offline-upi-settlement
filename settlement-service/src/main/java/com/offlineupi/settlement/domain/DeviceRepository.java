package com.offlineupi.settlement.domain;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface DeviceRepository extends JpaRepository<Device, String> {

    List<Device> findByOwnerVpa(String ownerVpa);
}

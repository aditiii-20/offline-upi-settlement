package com.offlineupi.settlement.domain;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface FraudAlertRepository extends JpaRepository<FraudAlert, Long> {

    List<FraudAlert> findTop100ByOrderByIdDesc();

    List<FraudAlert> findByDeviceIdOrderByIdDesc(String deviceId);
}

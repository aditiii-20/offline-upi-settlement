package com.offlineupi.settlement.domain;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface OfflinePaymentRepository extends JpaRepository<OfflinePayment, String> {

    /** Rows of {status, count}. */
    @Query("select p.status, count(p) from OfflinePayment p group by p.status")
    List<Object[]> countByStatus();

    /** Rows of {reason, count} for rejected payments. */
    @Query("select p.reason, count(p) from OfflinePayment p where p.reason is not null group by p.reason")
    List<Object[]> countByReason();

    List<OfflinePayment> findByDeviceIdOrderByCounter(String deviceId);
}

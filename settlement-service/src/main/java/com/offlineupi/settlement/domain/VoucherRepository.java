package com.offlineupi.settlement.domain;

import java.time.Instant;
import java.util.List;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface VoucherRepository extends JpaRepository<Voucher, String> {

    @Query("""
            select coalesce(sum(v.limitPaise - v.settledPaise), 0) from Voucher v
            where v.deviceId = :deviceId and v.status = :status""")
    long outstandingForDevice(@Param("deviceId") String deviceId, @Param("status") VoucherStatus status);

    @Query("select v.serial from Voucher v where v.status = :status and v.expiresAt < :cutoff order by v.expiresAt")
    List<String> findSerialsExpiredBefore(@Param("status") VoucherStatus status, @Param("cutoff") Instant cutoff,
                                          Pageable page);

    @Query("select coalesce(sum(v.limitPaise - v.settledPaise), 0) from Voucher v where v.status = :status")
    long totalOutstanding(@Param("status") VoucherStatus status);
}

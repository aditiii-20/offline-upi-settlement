package com.offlineupi.settlement.domain;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface LedgerEntryRepository extends JpaRepository<LedgerEntry, Long> {

    @Query("select coalesce(sum(e.amountPaise), 0) from LedgerEntry e where e.direction = :direction")
    long sumByDirection(@Param("direction") EntryDirection direction);

    /** Rows of {accountId, direction, sum(amount)}. */
    @Query("select e.accountId, e.direction, sum(e.amountPaise) from LedgerEntry e group by e.accountId, e.direction")
    List<Object[]> sumsByAccountAndDirection();

    List<LedgerEntry> findByTransactionId(UUID transactionId);
}

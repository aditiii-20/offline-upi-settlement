package com.offlineupi.settlement.domain;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface ProcessedPacketRepository extends JpaRepository<ProcessedPacket, String> {

    /** Rows of {outcome, count}. */
    @Query("select p.outcome, count(p) from ProcessedPacket p group by p.outcome")
    List<Object[]> countByOutcome();
}

package com.offlineupi.settlement.domain;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface AccountRepository extends JpaRepository<Account, Long> {

    /** Id-only lookup: loads no entity, so the ledger can later lock the row and read a fresh balance. */
    @Query("select a.id from Account a where a.vpa = :vpa and a.kind = :kind")
    Optional<Long> findIdByVpaAndKind(@Param("vpa") String vpa, @Param("kind") AccountKind kind);

    List<Account> findByVpaOrderByKind(String vpa);

    boolean existsByVpa(String vpa);

    @Query("select coalesce(sum(a.balancePaise), 0) from Account a")
    long sumOfBalances();
}

package com.offlineupi.settlement.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;

/**
 * A ledger account. Its balance is a cache of its ledger entries and only {@code LedgerService} may change it.
 */
@Entity
@Table(name = "accounts")
public class Account {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private String vpa;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private AccountKind kind;

    @Column(name = "holder_name", nullable = false)
    private String holderName;

    @Column(name = "balance_paise", nullable = false)
    private long balancePaise;

    @Version
    private long version;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected Account() {
    }

    public Account(String vpa, AccountKind kind, String holderName, Instant createdAt) {
        this.vpa = vpa;
        this.kind = kind;
        this.holderName = holderName;
        this.createdAt = createdAt;
    }

    public void applyDelta(long deltaPaise) {
        balancePaise = Math.addExact(balancePaise, deltaPaise);
    }

    public Long getId() {
        return id;
    }

    public String getVpa() {
        return vpa;
    }

    public AccountKind getKind() {
        return kind;
    }

    public String getHolderName() {
        return holderName;
    }

    public long getBalancePaise() {
        return balancePaise;
    }
}

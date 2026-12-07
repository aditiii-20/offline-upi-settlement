package com.offlineupi.settlement.domain;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ServerKeyRepository extends JpaRepository<ServerKey, String> {

    List<ServerKey> findByPurposeAndStatusOrderByCreatedAtDesc(KeyPurpose purpose, KeyStatus status);
}

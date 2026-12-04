package com.bidvault.identity.domain;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface RsaSigningKeyRepository extends JpaRepository<RsaSigningKeyEntity, String> {
    Optional<RsaSigningKeyEntity> findFirstByActiveTrueOrderByCreatedAtDesc();
}

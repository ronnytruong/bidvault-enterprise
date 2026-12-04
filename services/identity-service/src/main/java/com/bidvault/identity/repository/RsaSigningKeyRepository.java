package com.bidvault.identity.repository;

import com.bidvault.identity.model.entity.RsaSigningKeyEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface RsaSigningKeyRepository extends JpaRepository<RsaSigningKeyEntity, String> {
    Optional<RsaSigningKeyEntity> findFirstByActiveTrueOrderByCreatedAtDesc();
}

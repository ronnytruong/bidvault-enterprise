package com.bidvault.wallet.repository;

import com.bidvault.wallet.model.entity.WalletEntity;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface WalletRepository extends JpaRepository<WalletEntity, UUID> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT w FROM WalletEntity w WHERE w.userId = :userId")
    Optional<WalletEntity> findByIdForUpdate(@Param("userId") UUID userId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT w FROM WalletEntity w WHERE w.userId IN :userIds ORDER BY w.userId ASC")
    List<WalletEntity> findAllByUserIdInOrderByUserIdAscForUpdate(@Param("userIds") Collection<UUID> userIds);

    @Modifying
    @Query(value = """
            INSERT INTO wallets (user_id, wallet_type, available_balance, frozen_balance, version, updated_at)
            VALUES (:userId, :walletType, 0.0000, 0.0000, 0, NOW())
            ON CONFLICT (user_id) DO NOTHING
            """, nativeQuery = true)
    void insertIfAbsent(@Param("userId") UUID userId, @Param("walletType") String walletType);

    @Query("""
            SELECT COUNT(w) FROM WalletEntity w
            WHERE w.walletType <> com.bidvault.wallet.model.entity.WalletType.SYSTEM_EXTERNAL_FUNDING
              AND w.availableBalance < 0
            """)
    long countInvalidNegativeAvailableBalances();

    @Query("""
            SELECT COUNT(w) FROM WalletEntity w
            WHERE w.frozenBalance < 0
               OR (w.walletType = com.bidvault.wallet.model.entity.WalletType.SYSTEM_EXTERNAL_FUNDING AND w.frozenBalance <> 0)
            """)
    long countInvalidFrozenBalances();

    @Query("SELECT COALESCE(SUM(w.frozenBalance), 0) FROM WalletEntity w")
    BigDecimal sumTotalFrozenBalance();
}

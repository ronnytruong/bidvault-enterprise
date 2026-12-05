package com.bidvault.auction.grpc;

import com.bidvault.auction.config.AuctionProperties;
import com.bidvault.auction.exception.AuctionErrorCode;
import com.bidvault.common.web.exception.BidVaultException;
import com.bidvault.proto.wallet.v1.CancelHoldRequest;
import com.bidvault.proto.wallet.v1.CancelHoldResponse;
import com.bidvault.proto.wallet.v1.HoldFundsRequest;
import com.bidvault.proto.wallet.v1.HoldFundsResponse;
import com.bidvault.proto.wallet.v1.VerifyAvailableFundsRequest;
import com.bidvault.proto.wallet.v1.VerifyAvailableFundsResponse;
import com.bidvault.proto.wallet.v1.WalletGrpcServiceGrpc;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.grpc.StatusRuntimeException;
import lombok.extern.slf4j.Slf4j;
import net.devh.boot.grpc.client.inject.GrpcClient;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

@Slf4j
@Component
public class WalletGrpcClient {

    @GrpcClient("wallet-service")
    private WalletGrpcServiceGrpc.WalletGrpcServiceBlockingStub walletStub;

    private final CircuitBreaker circuitBreaker;
    private final AuctionProperties properties;

    @Autowired
    public WalletGrpcClient(CircuitBreaker walletServiceCircuitBreaker, AuctionProperties properties) {
        this.circuitBreaker = walletServiceCircuitBreaker;
        this.properties = properties;
    }

    WalletGrpcClient(
            WalletGrpcServiceGrpc.WalletGrpcServiceBlockingStub walletStub,
            CircuitBreaker circuitBreaker,
            AuctionProperties properties
    ) {
        this.walletStub = walletStub;
        this.circuitBreaker = circuitBreaker;
        this.properties = properties;
    }

    public HoldFundsResponse holdFunds(
            UUID userId,
            UUID auctionId,
            BigDecimal targetMaxAmount,
            String idempotencyKey,
            String correlationId
    ) {
        HoldFundsRequest req = HoldFundsRequest.newBuilder()
                .setUserId(userId.toString())
                .setAuctionId(auctionId.toString())
                .setTargetMaxAmount(targetMaxAmount.toPlainString())
                .setIdempotencyKey(idempotencyKey)
                .setCorrelationId(nonNull(correlationId))
                .build();
        return executeProtected(() -> deadlineStub().holdFunds(req));
    }

    public VerifyAvailableFundsResponse verifyAvailableFunds(
            UUID userId,
            BigDecimal requiredAmount,
            String correlationId
    ) {
        VerifyAvailableFundsRequest req = VerifyAvailableFundsRequest.newBuilder()
                .setUserId(userId.toString())
                .setRequiredAmount(requiredAmount.toPlainString())
                .setCorrelationId(nonNull(correlationId))
                .build();
        return executeProtected(() -> deadlineStub().verifyAvailableFunds(req));
    }

    public CancelHoldResponse cancelHold(
            UUID userId,
            UUID auctionId,
            String idempotencyKey,
            String reason,
            String correlationId
    ) {
        CancelHoldRequest req = CancelHoldRequest.newBuilder()
                .setUserId(userId.toString())
                .setAuctionId(auctionId.toString())
                .setIdempotencyKey(idempotencyKey)
                .setReason(nonNull(reason))
                .setCorrelationId(nonNull(correlationId))
                .build();
        return executeProtected(() -> deadlineStub().cancelHold(req));
    }

    private WalletGrpcServiceGrpc.WalletGrpcServiceBlockingStub deadlineStub() {
        return walletStub.withDeadlineAfter(properties.getWalletTimeoutMs(), TimeUnit.MILLISECONDS);
    }

    private <T> T executeProtected(Supplier<T> call) {
        try {
            return circuitBreaker.executeSupplier(call);
        } catch (CallNotPermittedException ex) {
            log.warn("Wallet gRPC circuit breaker is OPEN");
            throw new BidVaultException(AuctionErrorCode.WALLET_UNAVAILABLE);
        } catch (StatusRuntimeException ex) {
            log.warn("Wallet gRPC failed with status={}", ex.getStatus(), ex);
            throw new BidVaultException(AuctionErrorCode.WALLET_UNAVAILABLE);
        } catch (RuntimeException ex) {
            log.warn("Unexpected failure calling wallet-service gRPC", ex);
            throw new BidVaultException(AuctionErrorCode.WALLET_UNAVAILABLE);
        }
    }

    private static String nonNull(String value) {
        return value == null ? "" : value;
    }
}

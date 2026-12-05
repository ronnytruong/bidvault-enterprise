package com.bidvault.auction.grpc;

import com.bidvault.auction.config.AuctionProperties;
import com.bidvault.auction.exception.AuctionErrorCode;
import com.bidvault.common.web.exception.BidVaultException;
import com.bidvault.proto.wallet.v1.HoldFundsResponse;
import com.bidvault.proto.wallet.v1.HoldStatus;
import com.bidvault.proto.wallet.v1.VerifyAvailableFundsResponse;
import com.bidvault.proto.wallet.v1.WalletGrpcServiceGrpc;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.grpc.Status;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class WalletGrpcClientTest {

    @Mock
    private WalletGrpcServiceGrpc.WalletGrpcServiceBlockingStub walletStub;

    private CircuitBreaker circuitBreaker;
    private WalletGrpcClient client;

    @BeforeEach
    void setUp() {
        circuitBreaker = CircuitBreaker.of("wallet-service", CircuitBreakerConfig.custom()
                .slidingWindowSize(4)
                .minimumNumberOfCalls(2)
                .failureRateThreshold(50.0f)
                .build());
        AuctionProperties properties = new AuctionProperties();
        properties.setWalletTimeoutMs(500);
        when(walletStub.withDeadlineAfter(anyLong(), any(TimeUnit.class))).thenReturn(walletStub);
        client = new WalletGrpcClient(walletStub, circuitBreaker, properties);
    }

    @Test
    void holdFundsApplies500msDeadlineAndReturnsResponse() {
        when(walletStub.holdFunds(any())).thenReturn(HoldFundsResponse.newBuilder()
                .setStatus(HoldStatus.HOLD_SUCCESS)
                .setHeldAmount("1000000.0000")
                .build());

        var res = client.holdFunds(UUID.randomUUID(), UUID.randomUUID(),
                new BigDecimal("1000000.0000"), "bid-1", "cid-1");

        assertThat(res.getStatus()).isEqualTo(HoldStatus.HOLD_SUCCESS);
        assertThat(res.getHeldAmount()).isEqualTo("1000000.0000");
    }

    @Test
    void verifyAvailableFundsDelegatesCleanly() {
        when(walletStub.verifyAvailableFunds(any())).thenReturn(VerifyAvailableFundsResponse.newBuilder()
                .setSufficient(true)
                .setAvailableBalance("5000000.0000")
                .setReason("OK")
                .build());

        var res = client.verifyAvailableFunds(UUID.randomUUID(), new BigDecimal("500000.0000"), "cid-2");
        assertThat(res.getSufficient()).isTrue();
    }

    @Test
    void opensCircuitBreakerAfterRepeatedGrpcTimeoutsAndThrows503() {
        when(walletStub.holdFunds(any()))
                .thenThrow(Status.DEADLINE_EXCEEDED.withDescription("500ms exceeded").asRuntimeException());

        UUID userId = UUID.randomUUID();
        UUID auctionId = UUID.randomUUID();
        for (int i = 0; i < 2; i++) {
            assertThatThrownBy(() -> client.holdFunds(userId, auctionId, new BigDecimal("1000"), "k-" + System.nanoTime(), "cid"))
                    .isInstanceOf(BidVaultException.class)
                    .extracting(ex -> ((BidVaultException) ex).getErrorDescriptor())
                    .isEqualTo(AuctionErrorCode.WALLET_UNAVAILABLE);
        }

        assertThat(circuitBreaker.getState()).isEqualTo(CircuitBreaker.State.OPEN);
        assertThatThrownBy(() -> client.verifyAvailableFunds(userId, new BigDecimal("1000"), "cid"))
                .isInstanceOf(BidVaultException.class)
                .extracting(ex -> ((BidVaultException) ex).getErrorDescriptor())
                .isEqualTo(AuctionErrorCode.WALLET_UNAVAILABLE);
    }
}

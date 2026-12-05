package com.bidvault.wallet.grpc;

import com.bidvault.common.web.exception.BidVaultException;
import com.bidvault.proto.wallet.v1.CancelHoldRequest;
import com.bidvault.proto.wallet.v1.CancelHoldResponse;
import com.bidvault.proto.wallet.v1.CancelHoldStatus;
import com.bidvault.proto.wallet.v1.HoldFundsRequest;
import com.bidvault.proto.wallet.v1.HoldFundsResponse;
import com.bidvault.proto.wallet.v1.HoldStatus;
import com.bidvault.proto.wallet.v1.VerifyAvailableFundsRequest;
import com.bidvault.proto.wallet.v1.VerifyAvailableFundsResponse;
import com.bidvault.wallet.exception.WalletErrorCode;
import com.bidvault.wallet.service.WalletCommandService;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.stub.StreamObserver;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class WalletGrpcServerTest {

    @Mock
    private WalletCommandService walletCommandService;

    private WalletGrpcServer grpcServer;
    private GrpcExceptionAdvice exceptionAdvice;

    @BeforeEach
    void setUp() {
        grpcServer = new WalletGrpcServer(walletCommandService);
        exceptionAdvice = new GrpcExceptionAdvice();
    }

    @Test
    void holdFundsDelegatesAndFormatsSuccessResponse() {
        UUID userId = UUID.randomUUID();
        UUID auctionId = UUID.randomUUID();
        when(walletCommandService.holdFunds(userId, auctionId, new BigDecimal("10000000"), "bid-1"))
                .thenReturn(new WalletCommandService.HoldResult(
                        HoldStatus.HOLD_SUCCESS,
                        new BigDecimal("10000000.0000"),
                        new BigDecimal("10000000.0000"),
                        new BigDecimal("5000000.0000"),
                        new BigDecimal("10000000.0000"),
                        ""
                ));

        CapturingObserver<HoldFundsResponse> observer = new CapturingObserver<>();
        grpcServer.holdFunds(
                HoldFundsRequest.newBuilder()
                        .setUserId(userId.toString())
                        .setAuctionId(auctionId.toString())
                        .setTargetMaxAmount("10000000")
                        .setIdempotencyKey("bid-1")
                        .setCorrelationId("corr-123")
                        .build(),
                observer
        );

        assertThat(observer.completed).isTrue();
        assertThat(observer.value.getStatus()).isEqualTo(HoldStatus.HOLD_SUCCESS);
        assertThat(observer.value.getHeldAmount()).isEqualTo("10000000.0000");
        assertThat(observer.value.getDeltaLocked()).isEqualTo("10000000.0000");
        assertThat(observer.value.getAvailableBalance()).isEqualTo("5000000.0000");
        assertThat(observer.value.getFrozenBalance()).isEqualTo("10000000.0000");
    }

    @Test
    void holdFundsReturnsInvalidRequestWithoutCallingServiceWhenMalformed() {
        CapturingObserver<HoldFundsResponse> observer = new CapturingObserver<>();
        grpcServer.holdFunds(
                HoldFundsRequest.newBuilder()
                        .setUserId("not-a-uuid")
                        .setAuctionId(UUID.randomUUID().toString())
                        .setTargetMaxAmount("-50")
                        .setIdempotencyKey("bid-bad")
                        .build(),
                observer
        );

        assertThat(observer.completed).isTrue();
        assertThat(observer.value.getStatus()).isEqualTo(HoldStatus.INVALID_REQUEST);
        assertThat(observer.value.getErrorMessage()).isNotBlank();
        verifyNoInteractions(walletCommandService);
    }

    @Test
    void holdFundsReturnsInvalidRequestWhenIdempotencyKeyBlank() {
        CapturingObserver<HoldFundsResponse> observer = new CapturingObserver<>();
        grpcServer.holdFunds(
                HoldFundsRequest.newBuilder()
                        .setUserId(UUID.randomUUID().toString())
                        .setAuctionId(UUID.randomUUID().toString())
                        .setTargetMaxAmount("1000")
                        .setIdempotencyKey("   ")
                        .build(),
                observer
        );

        assertThat(observer.completed).isTrue();
        assertThat(observer.value.getStatus()).isEqualTo(HoldStatus.INVALID_REQUEST);
        verifyNoInteractions(walletCommandService);
    }

    @Test
    void verifyAvailableFundsReturnsFormattedBalance() {
        UUID userId = UUID.randomUUID();
        when(walletCommandService.verifyAvailableFunds(userId, new BigDecimal("250000.50")))
                .thenReturn(new WalletCommandService.VerifyResult(true, new BigDecimal("500000.0000"), "OK"));

        CapturingObserver<VerifyAvailableFundsResponse> observer = new CapturingObserver<>();
        grpcServer.verifyAvailableFunds(
                VerifyAvailableFundsRequest.newBuilder()
                        .setUserId(userId.toString())
                        .setRequiredAmount("250000.50")
                        .setCorrelationId("corr-456")
                        .build(),
                observer
        );

        assertThat(observer.completed).isTrue();
        assertThat(observer.value.getSufficient()).isTrue();
        assertThat(observer.value.getAvailableBalance()).isEqualTo("500000.0000");
        assertThat(observer.value.getReason()).isEqualTo("OK");
    }

    @Test
    void verifyAvailableFundsHandlesMalformedInputGracefully() {
        CapturingObserver<VerifyAvailableFundsResponse> observer = new CapturingObserver<>();
        grpcServer.verifyAvailableFunds(
                VerifyAvailableFundsRequest.newBuilder()
                        .setUserId("bad-uuid")
                        .setRequiredAmount("abc")
                        .build(),
                observer
        );

        assertThat(observer.completed).isTrue();
        assertThat(observer.value.getSufficient()).isFalse();
        assertThat(observer.value.getAvailableBalance()).isEqualTo("0.0000");
        assertThat(observer.value.getReason()).isEqualTo("INVALID_REQUEST");
        verifyNoInteractions(walletCommandService);
    }

    @Test
    void cancelHoldDelegatesAndReturnsCancelledStatus() {
        UUID userId = UUID.randomUUID();
        UUID auctionId = UUID.randomUUID();
        when(walletCommandService.cancelHold(userId, auctionId, "comp-1", "Redis error"))
                .thenReturn(new WalletCommandService.CancelResult(
                        CancelHoldStatus.CANCELLED, new BigDecimal("10000000.0000")));

        CapturingObserver<CancelHoldResponse> observer = new CapturingObserver<>();
        grpcServer.cancelHold(
                CancelHoldRequest.newBuilder()
                        .setUserId(userId.toString())
                        .setAuctionId(auctionId.toString())
                        .setIdempotencyKey("comp-1")
                        .setReason("Redis error")
                        .build(),
                observer
        );

        assertThat(observer.completed).isTrue();
        assertThat(observer.value.getStatus()).isEqualTo(CancelHoldStatus.CANCELLED);
        assertThat(observer.value.getReleasedAmount()).isEqualTo("10000000.0000");
        verify(walletCommandService).cancelHold(userId, auctionId, "comp-1", "Redis error");
    }

    @Test
    void cancelHoldThrowsInvalidAmountWhenRequestMalformed() {
        CapturingObserver<CancelHoldResponse> observer = new CapturingObserver<>();
        assertThatThrownBy(() -> grpcServer.cancelHold(
                CancelHoldRequest.newBuilder()
                        .setUserId("invalid")
                        .setAuctionId(UUID.randomUUID().toString())
                        .setIdempotencyKey("comp-2")
                        .build(),
                observer
        )).isInstanceOf(BidVaultException.class);
        verifyNoInteractions(walletCommandService);
    }

    @Test
    void grpcExceptionAdviceMapsWalletCodesToGrpcStatus() {
        StatusRuntimeException notFound = exceptionAdvice.handleBidVaultException(
                new BidVaultException(WalletErrorCode.WALLET_NOT_FOUND));
        assertThat(notFound.getStatus().getCode()).isEqualTo(Status.Code.NOT_FOUND);
        assertThat(notFound.getStatus().getDescription()).contains("WAL_003");

        StatusRuntimeException conflict = exceptionAdvice.handleBidVaultException(
                new BidVaultException(WalletErrorCode.HOLD_ALREADY_CAPTURED));
        assertThat(conflict.getStatus().getCode()).isEqualTo(Status.Code.FAILED_PRECONDITION);
        assertThat(conflict.getStatus().getDescription()).contains("WAL_005");

        StatusRuntimeException invalid = exceptionAdvice.handleBidVaultException(
                new BidVaultException(WalletErrorCode.INVALID_AMOUNT));
        assertThat(invalid.getStatus().getCode()).isEqualTo(Status.Code.INVALID_ARGUMENT);
        assertThat(invalid.getStatus().getDescription()).contains("WAL_001");

        StatusRuntimeException internal = exceptionAdvice.handleUnexpectedException(
                new RuntimeException("boom"));
        assertThat(internal.getStatus().getCode()).isEqualTo(Status.Code.INTERNAL);
    }

    private static final class CapturingObserver<T> implements StreamObserver<T> {
        private T value;
        private boolean completed;

        @Override
        public void onNext(T value) {
            this.value = value;
        }

        @Override
        public void onError(Throwable t) {
            throw new AssertionError("Unexpected onError", t);
        }

        @Override
        public void onCompleted() {
            this.completed = true;
        }
    }
}

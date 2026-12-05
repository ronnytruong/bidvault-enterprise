package com.bidvault.wallet.grpc;

import com.bidvault.common.web.exception.BidVaultException;
import com.bidvault.proto.wallet.v1.CancelHoldRequest;
import com.bidvault.proto.wallet.v1.CancelHoldResponse;
import com.bidvault.proto.wallet.v1.HoldFundsRequest;
import com.bidvault.proto.wallet.v1.HoldFundsResponse;
import com.bidvault.proto.wallet.v1.HoldStatus;
import com.bidvault.proto.wallet.v1.VerifyAvailableFundsRequest;
import com.bidvault.proto.wallet.v1.VerifyAvailableFundsResponse;
import com.bidvault.proto.wallet.v1.WalletGrpcServiceGrpc;
import com.bidvault.wallet.exception.WalletErrorCode;
import com.bidvault.wallet.service.WalletCommandService;
import io.grpc.stub.StreamObserver;
import lombok.RequiredArgsConstructor;
import net.devh.boot.grpc.server.service.GrpcService;
import org.slf4j.MDC;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.UUID;

@GrpcService
@RequiredArgsConstructor
public class WalletGrpcServer extends WalletGrpcServiceGrpc.WalletGrpcServiceImplBase {

    private static final String ZERO_STR = "0.0000";
    private final WalletCommandService walletCommandService;

    @Override
    public void holdFunds(HoldFundsRequest request, StreamObserver<HoldFundsResponse> responseObserver) {
        withCorrelation(request.getCorrelationId(), () -> {
            UUID userId = parseUuid(request.getUserId());
            UUID auctionId = parseUuid(request.getAuctionId());
            BigDecimal targetAmount = parsePositiveAmount(request.getTargetMaxAmount());
            if (userId == null || auctionId == null || targetAmount == null || isBlank(request.getIdempotencyKey())) {
                responseObserver.onNext(HoldFundsResponse.newBuilder()
                        .setStatus(HoldStatus.INVALID_REQUEST)
                        .setHeldAmount(ZERO_STR)
                        .setDeltaLocked(ZERO_STR)
                        .setAvailableBalance(ZERO_STR)
                        .setFrozenBalance(ZERO_STR)
                        .setErrorMessage("Invalid userId, auctionId, amount, or idempotencyKey")
                        .build());
                responseObserver.onCompleted();
                return;
            }

            WalletCommandService.HoldResult result = walletCommandService.holdFunds(
                    userId, auctionId, targetAmount, request.getIdempotencyKey().trim());

            responseObserver.onNext(HoldFundsResponse.newBuilder()
                    .setStatus(result.status())
                    .setHeldAmount(formatAmount(result.heldAmount()))
                    .setDeltaLocked(formatAmount(result.deltaLocked()))
                    .setAvailableBalance(formatAmount(result.availableBalance()))
                    .setFrozenBalance(formatAmount(result.frozenBalance()))
                    .setErrorMessage(result.errorMessage() == null ? "" : result.errorMessage())
                    .build());
            responseObserver.onCompleted();
        });
    }

    @Override
    public void verifyAvailableFunds(
            VerifyAvailableFundsRequest request,
            StreamObserver<VerifyAvailableFundsResponse> responseObserver
    ) {
        withCorrelation(request.getCorrelationId(), () -> {
            UUID userId = parseUuid(request.getUserId());
            BigDecimal requiredAmount = parsePositiveAmount(request.getRequiredAmount());
            if (userId == null || requiredAmount == null) {
                responseObserver.onNext(VerifyAvailableFundsResponse.newBuilder()
                        .setSufficient(false)
                        .setAvailableBalance(ZERO_STR)
                        .setReason("INVALID_REQUEST")
                        .build());
                responseObserver.onCompleted();
                return;
            }

            WalletCommandService.VerifyResult result = walletCommandService.verifyAvailableFunds(userId, requiredAmount);
            responseObserver.onNext(VerifyAvailableFundsResponse.newBuilder()
                    .setSufficient(result.sufficient())
                    .setAvailableBalance(formatAmount(result.availableBalance()))
                    .setReason(result.reason() == null ? "" : result.reason())
                    .build());
            responseObserver.onCompleted();
        });
    }

    @Override
    public void cancelHold(CancelHoldRequest request, StreamObserver<CancelHoldResponse> responseObserver) {
        withCorrelation(request.getCorrelationId(), () -> {
            UUID userId = parseUuid(request.getUserId());
            UUID auctionId = parseUuid(request.getAuctionId());
            if (userId == null || auctionId == null || isBlank(request.getIdempotencyKey())) {
                throw new BidVaultException(WalletErrorCode.INVALID_AMOUNT);
            }

            WalletCommandService.CancelResult result = walletCommandService.cancelHold(
                    userId, auctionId, request.getIdempotencyKey().trim(), request.getReason());

            responseObserver.onNext(CancelHoldResponse.newBuilder()
                    .setStatus(result.status())
                    .setReleasedAmount(formatAmount(result.releasedAmount()))
                    .build());
            responseObserver.onCompleted();
        });
    }

    private static void withCorrelation(String correlationId, Runnable action) {
        String previous = MDC.get("correlationId");
        boolean set = correlationId != null && !correlationId.isBlank();
        if (set) {
            MDC.put("correlationId", correlationId.trim());
        }
        try {
            action.run();
        } finally {
            if (set) {
                if (previous != null) {
                    MDC.put("correlationId", previous);
                } else {
                    MDC.remove("correlationId");
                }
            }
        }
    }

    private static UUID parseUuid(String raw) {
        if (isBlank(raw)) {
            return null;
        }
        try {
            return UUID.fromString(raw.trim());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static BigDecimal parsePositiveAmount(String raw) {
        if (isBlank(raw)) {
            return null;
        }
        try {
            BigDecimal value = new BigDecimal(raw.trim());
            if (value.compareTo(BigDecimal.ZERO) <= 0 || value.stripTrailingZeros().scale() > 4) {
                return null;
            }
            return value;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private static String formatAmount(BigDecimal value) {
        return value == null ? ZERO_STR : value.setScale(4, RoundingMode.UNNECESSARY).toPlainString();
    }
}

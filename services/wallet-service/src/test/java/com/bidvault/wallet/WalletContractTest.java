package com.bidvault.wallet;

import com.bidvault.proto.wallet.v1.HoldFundsRequest;
import com.bidvault.proto.wallet.v1.WalletGrpcServiceGrpc;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class WalletContractTest {

    @Test
    void generatedGrpcContractIsAccessible() {
        HoldFundsRequest request = HoldFundsRequest.newBuilder()
                .setUserId("u1")
                .setAuctionId("a1")
                .setTargetMaxAmount("1000000.0000")
                .build();
        assertThat(request.getTargetMaxAmount()).isEqualTo("1000000.0000");
        assertThat(WalletGrpcServiceGrpc.getHoldFundsMethod().getFullMethodName())
                .isEqualTo("com.bidvault.proto.wallet.v1.WalletGrpcService/HoldFunds");
    }
}

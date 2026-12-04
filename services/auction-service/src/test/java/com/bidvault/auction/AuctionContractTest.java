package com.bidvault.auction;

import com.bidvault.proto.wallet.v1.VerifyAvailableFundsRequest;
import com.bidvault.proto.wallet.v1.WalletGrpcServiceGrpc;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(properties = {"server.port=0"})
class AuctionContractTest {

    @Test
    void contextLoadsAndGeneratedGrpcClientStubIsAccessible() {
        VerifyAvailableFundsRequest req = VerifyAvailableFundsRequest.newBuilder()
                .setUserId("u2")
                .setRequiredAmount("500000.0000")
                .build();
        assertThat(req.getRequiredAmount()).isEqualTo("500000.0000");
        assertThat(WalletGrpcServiceGrpc.getVerifyAvailableFundsMethod().getFullMethodName())
                .isEqualTo("com.bidvault.proto.wallet.v1.WalletGrpcService/VerifyAvailableFunds");
    }
}

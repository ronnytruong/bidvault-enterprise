package com.bidvault.auction;

import com.bidvault.auction.mapper.AuctionMapper;
import com.bidvault.auction.model.dto.AuctionDetailResponse;
import com.bidvault.auction.model.entity.AuctionEntity;
import com.bidvault.auction.model.entity.AuctionStatus;
import com.bidvault.proto.wallet.v1.VerifyAvailableFundsRequest;
import com.bidvault.proto.wallet.v1.WalletGrpcServiceGrpc;
import org.junit.jupiter.api.Test;
import org.mapstruct.factory.Mappers;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class AuctionContractTest {

    @Test
    void generatedGrpcClientStubAndMapStructMapperWorkCleanly() {
        VerifyAvailableFundsRequest req = VerifyAvailableFundsRequest.newBuilder()
                .setUserId("u2")
                .setRequiredAmount("500000.0000")
                .build();
        assertThat(req.getRequiredAmount()).isEqualTo("500000.0000");
        assertThat(WalletGrpcServiceGrpc.getVerifyAvailableFundsMethod().getFullMethodName())
                .isEqualTo("com.bidvault.proto.wallet.v1.WalletGrpcService/VerifyAvailableFunds");

        AuctionEntity entity = new AuctionEntity();
        entity.setId(UUID.randomUUID());
        entity.setSellerId(UUID.randomUUID());
        entity.setTitle("Vintage Seiko Chronograph");
        entity.setDescription("Caliber 6139 automatic");
        entity.setCategory("WATCHES");
        entity.setImageUrls(List.of("https://cdn.example/1.jpg"));
        entity.setStartPrice(new BigDecimal("1000000.0000"));
        entity.setCurrentPrice(new BigDecimal("1250000.0000"));
        entity.setStepPrice(new BigDecimal("50000.0000"));
        entity.setStatus(AuctionStatus.ACTIVE);
        entity.setStartTime(Instant.now());
        entity.setEndTime(Instant.now().plusSeconds(3600));
        entity.setAntiSnipeCount(1);
        entity.setMaxAntiSnipeCount(10);

        AuctionMapper mapper = Mappers.getMapper(AuctionMapper.class);
        AuctionDetailResponse dto = mapper.toDetailResponse(entity);
        assertThat(dto.id()).isEqualTo(entity.getId());
        assertThat(dto.title()).isEqualTo("Vintage Seiko Chronograph");
        assertThat(dto.imageUrls()).containsExactly("https://cdn.example/1.jpg");
        assertThat(dto.currentPrice()).isEqualByComparingTo("1250000.0000");
    }
}

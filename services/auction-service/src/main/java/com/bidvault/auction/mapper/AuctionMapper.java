package com.bidvault.auction.mapper;

import com.bidvault.auction.model.dto.AuctionDetailResponse;
import com.bidvault.auction.model.dto.BidHistoryItemResponse;
import com.bidvault.auction.model.entity.AuctionEntity;
import com.bidvault.auction.model.entity.BidEntity;
import org.mapstruct.Mapper;

@Mapper(componentModel = "spring")
public interface AuctionMapper {

    AuctionDetailResponse toDetailResponse(AuctionEntity entity);

    BidHistoryItemResponse toBidHistoryItem(BidEntity entity);
}

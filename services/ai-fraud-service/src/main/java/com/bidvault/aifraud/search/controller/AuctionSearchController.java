package com.bidvault.aifraud.search.controller;

import com.bidvault.aifraud.search.model.dto.AuctionSearchResponse;
import com.bidvault.aifraud.search.service.AuctionSearchStore;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;

@RestController
@RequiredArgsConstructor
public class AuctionSearchController {

    private final AuctionSearchStore searchStore;

    @GetMapping({"/api/v1/auctions/search", "/api/v1/ai/search"})
    public AuctionSearchResponse search(
            @RequestParam(required = false) String q,
            @RequestParam(required = false) String category,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) BigDecimal minPrice,
            @RequestParam(required = false) BigDecimal maxPrice,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size
    ) {
        int safePage = Math.max(0, page);
        int safeSize = Math.min(Math.max(1, size), 100);
        return searchStore.search(q, category, status, minPrice, maxPrice, safePage, safeSize);
    }
}

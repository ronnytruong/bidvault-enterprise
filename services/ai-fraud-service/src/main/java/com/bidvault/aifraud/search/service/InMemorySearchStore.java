package com.bidvault.aifraud.search.service;

import com.bidvault.aifraud.search.model.dto.AuctionDocument;
import com.bidvault.aifraud.search.model.dto.AuctionSearchResponse;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

@Component
@ConditionalOnProperty(name = "bidvault.search.mode", havingValue = "memory")
public class InMemorySearchStore implements AuctionSearchStore {

    private final ConcurrentHashMap<UUID, AuctionDocument> documents = new ConcurrentHashMap<>();

    @Override
    public void upsert(AuctionDocument document) {
        documents.put(document.id(), document);
    }

    @Override
    public AuctionSearchResponse search(
            String query, String category, String status,
            BigDecimal minPrice, BigDecimal maxPrice, int page, int size
    ) {
        String needle = query == null || query.isBlank() ? null : query.trim().toLowerCase(Locale.ROOT);
        List<AuctionDocument> filtered = documents.values().stream()
                .filter(d -> needle == null
                        || containsIgnoreCase(d.title(), needle)
                        || containsIgnoreCase(d.description(), needle)
                        || containsIgnoreCase(d.category(), needle))
                .filter(d -> isBlank(category) || category.equalsIgnoreCase(d.category()))
                .filter(d -> isBlank(status) || status.equalsIgnoreCase(d.status()))
                .filter(d -> minPrice == null || (d.currentPrice() != null && d.currentPrice().compareTo(minPrice) >= 0))
                .filter(d -> maxPrice == null || (d.currentPrice() != null && d.currentPrice().compareTo(maxPrice) <= 0))
                .sorted(Comparator.comparing(
                        AuctionDocument::endTime,
                        Comparator.nullsLast(Comparator.naturalOrder())
                ))
                .toList();

        int fromIndex = Math.min(page * size, filtered.size());
        int toIndex = Math.min(fromIndex + size, filtered.size());
        return new AuctionSearchResponse(filtered.subList(fromIndex, toIndex), filtered.size(), page, size);
    }

    private static boolean containsIgnoreCase(String field, String needle) {
        return field != null && field.toLowerCase(Locale.ROOT).contains(needle);
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }
}

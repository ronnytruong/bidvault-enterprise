package com.bidvault.aifraud.search.service;

import com.bidvault.aifraud.config.SearchProperties;
import com.bidvault.aifraud.exception.AiFraudErrorCode;
import com.bidvault.aifraud.search.model.dto.AuctionDocument;
import com.bidvault.aifraud.search.model.dto.AuctionSearchResponse;
import com.bidvault.common.web.exception.BidVaultException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Slf4j
@Component
@ConditionalOnProperty(name = "bidvault.search.mode", havingValue = "elasticsearch", matchIfMissing = true)
public class ElasticsearchSearchStore implements AuctionSearchStore {

    private final RestClient restClient;
    private final SearchProperties properties;
    private final ObjectMapper objectMapper;

    @Autowired
    public ElasticsearchSearchStore(SearchProperties properties, ObjectMapper objectMapper) {
        this(RestClient.builder().baseUrl(properties.getElasticsearchUri()).build(), properties, objectMapper);
    }

    protected ElasticsearchSearchStore(RestClient restClient, SearchProperties properties, ObjectMapper objectMapper) {
        this.restClient = restClient;
        this.properties = properties;
        this.objectMapper = objectMapper;
    }

    @Override
    public void upsert(AuctionDocument document) {
        try {
            restClient.put()
                    .uri("/{index}/_doc/{id}", properties.getIndexName(), document.id())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(document)
                    .retrieve()
                    .toBodilessEntity();
        } catch (Exception ex) {
            log.error("Failed upserting auction {} to Elasticsearch", document.id(), ex);
            throw new BidVaultException(AiFraudErrorCode.SEARCH_UNAVAILABLE);
        }
    }

    @Override
    public AuctionSearchResponse search(
            String query, String category, String status,
            BigDecimal minPrice, BigDecimal maxPrice, int page, int size
    ) {
        Map<String, Object> dsl = buildQueryDsl(query, category, status, minPrice, maxPrice, page, size);
        try {
            String raw = restClient.post()
                    .uri("/{index}/_search", properties.getIndexName())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(dsl)
                    .retrieve()
                    .body(String.class);

            JsonNode root = objectMapper.readTree(raw);
            JsonNode hitsWrapper = root.path("hits");
            long total = hitsWrapper.path("total").path("value").asLong(0L);
            List<AuctionDocument> results = new ArrayList<>();
            for (JsonNode hit : hitsWrapper.path("hits")) {
                results.add(objectMapper.treeToValue(hit.path("_source"), AuctionDocument.class));
            }
            return new AuctionSearchResponse(results, total, page, size);
        } catch (HttpClientErrorException.NotFound missingIndex) {
            return new AuctionSearchResponse(List.of(), 0L, page, size);
        } catch (Exception ex) {
            log.error("Elasticsearch search query failed", ex);
            throw new BidVaultException(AiFraudErrorCode.SEARCH_UNAVAILABLE);
        }
    }

    private static Map<String, Object> buildQueryDsl(
            String query, String category, String status,
            BigDecimal minPrice, BigDecimal maxPrice, int page, int size
    ) {
        List<Map<String, Object>> must = new ArrayList<>();
        if (query != null && !query.isBlank()) {
            must.add(Map.of("multi_match", Map.of(
                    "query", query.trim(),
                    "fields", List.of("title^2", "description", "category")
            )));
        }
        List<Map<String, Object>> filter = new ArrayList<>();
        if (category != null && !category.isBlank()) {
            filter.add(Map.of("term", Map.of("category.keyword", category.trim())));
        }
        if (status != null && !status.isBlank()) {
            filter.add(Map.of("term", Map.of("status.keyword", status.trim())));
        }
        if (minPrice != null || maxPrice != null) {
            Map<String, Object> range = new LinkedHashMap<>();
            if (minPrice != null) {
                range.put("gte", minPrice);
            }
            if (maxPrice != null) {
                range.put("lte", maxPrice);
            }
            filter.add(Map.of("range", Map.of("currentPrice", range)));
        }

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("from", page * size);
        body.put("size", size);
        body.put("query", Map.of("bool", Map.of("must", must, "filter", filter)));
        return body;
    }
}

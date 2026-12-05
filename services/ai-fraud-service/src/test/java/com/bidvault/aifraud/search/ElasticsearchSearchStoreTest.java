package com.bidvault.aifraud.search;

import com.bidvault.aifraud.config.SearchProperties;
import com.bidvault.aifraud.search.model.dto.AuctionDocument;
import com.bidvault.aifraud.search.service.ElasticsearchSearchStore;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withResourceNotFound;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class ElasticsearchSearchStoreTest {

    private MockRestServiceServer server;
    private ElasticsearchSearchStore store;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder().baseUrl("http://localhost:9200");
        server = MockRestServiceServer.bindTo(builder).build();

        SearchProperties props = new SearchProperties();
        props.setElasticsearchUri("http://localhost:9200");
        props.setIndexName("auctions");

        ObjectMapper mapper = new ObjectMapper()
                .registerModule(new JavaTimeModule())
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

        // Construct via package-private constructor by passing builder.build() bound to MockRestServiceServer
        store = new TestableEsStore(builder.build(), props, mapper);
    }

    @Test
    void upsertsDocumentAndParsesSearchResponse() {
        UUID id = UUID.randomUUID();
        UUID sellerId = UUID.randomUUID();
        AuctionDocument doc = new AuctionDocument(
                id, sellerId, "Grand Seiko Snowflake", "Spring Drive", "WATCHES",
                "ACTIVE", new BigDecimal("75000000.0000"), Instant.parse("2026-12-20T10:00:00Z")
        );

        server.expect(requestTo("http://localhost:9200/auctions/_doc/" + id))
                .andExpect(method(HttpMethod.PUT))
                .andExpect(content().string(containsString("Grand Seiko Snowflake")))
                .andRespond(withSuccess("{\"result\":\"created\"}", MediaType.APPLICATION_JSON));

        server.expect(requestTo("http://localhost:9200/auctions/_search"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(content().string(containsString("multi_match")))
                .andRespond(withSuccess("""
                        {
                          "hits": {
                            "total": {"value": 1},
                            "hits": [
                              {
                                "_source": {
                                  "id": "%s",
                                  "sellerId": "%s",
                                  "title": "Grand Seiko Snowflake",
                                  "description": "Spring Drive",
                                  "category": "WATCHES",
                                  "status": "ACTIVE",
                                  "currentPrice": 75000000.0000,
                                  "endTime": "2026-12-20T10:00:00Z"
                                }
                              }
                            ]
                          }
                        }
                        """.formatted(id, sellerId), MediaType.APPLICATION_JSON));

        store.upsert(doc);
        var res = store.search("Seiko", "WATCHES", "ACTIVE", null, null, 0, 20);
        assertThat(res.total()).isEqualTo(1);
        assertThat(res.hits()).hasSize(1);
        assertThat(res.hits().getFirst().title()).isEqualTo("Grand Seiko Snowflake");
        server.verify();
    }

    @Test
    void returnsEmptyResultsWhenIndexDoesNotExistYet() {
        server.expect(requestTo("http://localhost:9200/auctions/_search"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withResourceNotFound());

        var res = store.search("missing", null, null, null, null, 0, 20);
        assertThat(res.total()).isZero();
        assertThat(res.hits()).isEmpty();
        server.verify();
    }

    private static final class TestableEsStore extends ElasticsearchSearchStore {
        TestableEsStore(RestClient restClient, SearchProperties props, ObjectMapper mapper) {
            super(restClient, props, mapper);
        }
    }
}

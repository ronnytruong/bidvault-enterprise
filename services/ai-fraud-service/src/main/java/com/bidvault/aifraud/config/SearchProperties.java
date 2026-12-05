package com.bidvault.aifraud.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

@Getter
@Setter
@ConfigurationProperties(prefix = "bidvault.search")
public class SearchProperties {

    private String mode = "elasticsearch";
    private String elasticsearchUri = "http://localhost:9200";
    private String indexName = "auctions";
}

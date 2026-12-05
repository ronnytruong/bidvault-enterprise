package com.bidvault.auction.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

@Getter
@Setter
@ConfigurationProperties(prefix = "bidvault.auction")
public class AuctionProperties {

    private long lockWaitMs = 400;
    private long lockLeaseMs = 5000;
    private long walletTimeoutMs = 500;
    private long antiSnipeThresholdSeconds = 15;
    private long antiSnipeExtendSeconds = 30;
    private int defaultMaxAntiSnipeCount = 10;
    private long idempotencyTtlHours = 24;
    private boolean closeSchedulerEnabled = true;
    private int closeBatchSize = 50;
}

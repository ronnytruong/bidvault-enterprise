package com.bidvault.common.web.kafka;

/**
 * Canonical Kafka topic names shared across BidVault services and Debezium EventRouter.
 */
public final class KafkaTopics {

    private KafkaTopics() {
    }

    public static final String AUCTION_EVENTS = "auction.events";
    public static final String WALLET_COMMANDS = "wallet.commands";
    public static final String WALLET_EVENTS = "wallet.events";
    public static final String FRAUD_COMMANDS = "fraud.commands";
    public static final String FRAUD_ALERTS = "fraud.alert";
    public static final String AUCTION_CDC = "bidvault.cdc.auction_db.public.auctions";
    public static final String DLT_SUFFIX = ".DLT";
}

package com.bidvault.realtime.service;

import com.bidvault.common.web.kafka.KafkaTopics;
import com.bidvault.realtime.model.dto.RealtimeEnvelope;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

@Component
public class RealtimeDestinationMapper {

    public List<RealtimeEnvelope> map(String topic, String eventType, JsonNode payload) {
        if (payload == null) {
            return List.of();
        }
        Set<String> destinations = new LinkedHashSet<>();

        switch (topic) {
            case KafkaTopics.AUCTION_EVENTS -> {
                String auctionId = textOrNull(payload, "auctionId");
                if (auctionId != null) {
                    destinations.add("/topic/auctions/" + auctionId);
                }
            }
            case KafkaTopics.WALLET_EVENTS -> {
                addUserWalletTopic(destinations, textOrNull(payload, "userId"));
                addUserWalletTopic(destinations, textOrNull(payload, "winnerId"));
                String auctionId = textOrNull(payload, "auctionId");
                if (auctionId != null && "AUCTION_FUNDS_CAPTURED".equals(eventType)) {
                    destinations.add("/topic/auctions/" + auctionId);
                }
            }
            case KafkaTopics.FRAUD_ALERTS -> destinations.add("/topic/admin/alerts");
            default -> {
                // Unknown topic ignored cleanly
            }
        }

        List<RealtimeEnvelope> result = new ArrayList<>(destinations.size());
        for (String destination : destinations) {
            result.add(new RealtimeEnvelope(destination, eventType, payload));
        }
        return result;
    }

    private static void addUserWalletTopic(Set<String> destinations, String userId) {
        if (userId != null) {
            destinations.add("/topic/wallets/" + userId);
        }
    }

    private static String textOrNull(JsonNode node, String field) {
        if (!node.hasNonNull(field)) {
            return null;
        }
        String raw = node.get(field).asText("").trim();
        return raw.isEmpty() ? null : raw;
    }
}

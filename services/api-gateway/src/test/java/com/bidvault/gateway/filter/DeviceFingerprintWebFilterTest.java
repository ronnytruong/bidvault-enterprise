package com.bidvault.gateway.filter;

import com.bidvault.common.web.constant.HeaderConstants;
import com.bidvault.common.web.exception.BidVaultException;
import com.bidvault.common.web.exception.CommonErrorCode;
import org.junit.jupiter.api.Test;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;

class DeviceFingerprintWebFilterTest {

    private final DeviceFingerprintWebFilter filter = new DeviceFingerprintWebFilter();

    @Test
    void rejectsPostBidWithoutDeviceFingerprint() {
        MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.post("/api/v1/auctions/123/bids").build()
        );
        AtomicBoolean called = new AtomicBoolean(false);
        WebFilterChain chain = ex -> {
            called.set(true);
            return Mono.empty();
        };

        StepVerifier.create(filter.filter(exchange, chain))
                .expectErrorMatches(ex -> ex instanceof BidVaultException bve
                        && bve.getErrorDescriptor() == CommonErrorCode.MISSING_DEVICE_FINGERPRINT)
                .verify();

        assertThat(called).isFalse();
    }

    @Test
    void allowsPostBidWithValidDeviceFingerprint() {
        MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.post("/api/v1/auctions/123/bids")
                        .header(HeaderConstants.DEVICE_FINGERPRINT, "fp-valid-device")
                        .build()
        );
        AtomicBoolean called = new AtomicBoolean(false);
        WebFilterChain chain = ex -> {
            called.set(true);
            return Mono.empty();
        };

        StepVerifier.create(filter.filter(exchange, chain)).verifyComplete();

        assertThat(called).isTrue();
    }

    @Test
    void allowsPublicGetAuctionsWithoutDeviceFingerprint() {
        MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/api/v1/auctions/123").build()
        );
        AtomicBoolean called = new AtomicBoolean(false);
        WebFilterChain chain = ex -> {
            called.set(true);
            return Mono.empty();
        };

        StepVerifier.create(filter.filter(exchange, chain)).verifyComplete();

        assertThat(called).isTrue();
    }
}

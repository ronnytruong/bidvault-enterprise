package com.bidvault.gateway.filter;

import com.bidvault.common.web.constant.HeaderConstants;
import org.junit.jupiter.api.Test;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.net.InetSocketAddress;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

class CorrelationAndIpWebFilterTest {

    private final CorrelationAndIpWebFilter filter = new CorrelationAndIpWebFilter();

    @Test
    void generatesCorrelationIdAndPopulatesForwardedForWhenMissing() {
        MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/api/v1/auctions")
                        .remoteAddress(new InetSocketAddress("10.0.0.42", 55000))
                        .build()
        );
        AtomicReference<String> downstreamCid = new AtomicReference<>();
        AtomicReference<String> downstreamXff = new AtomicReference<>();
        WebFilterChain chain = ex -> {
            downstreamCid.set(ex.getRequest().getHeaders().getFirst(HeaderConstants.CORRELATION_ID));
            downstreamXff.set(ex.getRequest().getHeaders().getFirst(HeaderConstants.FORWARDED_FOR));
            return Mono.empty();
        };

        StepVerifier.create(filter.filter(exchange, chain)).verifyComplete();

        assertThat(downstreamCid.get()).isNotBlank();
        assertThat(exchange.getResponse().getHeaders().getFirst(HeaderConstants.CORRELATION_ID))
                .isEqualTo(downstreamCid.get());
        assertThat(downstreamXff.get()).isEqualTo("10.0.0.42");
    }
}

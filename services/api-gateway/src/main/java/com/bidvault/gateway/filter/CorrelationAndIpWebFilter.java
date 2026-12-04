package com.bidvault.gateway.filter;

import com.bidvault.common.web.constant.HeaderConstants;
import org.springframework.core.Ordered;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

import java.net.InetSocketAddress;
import java.util.UUID;

@Component
public class CorrelationAndIpWebFilter implements WebFilter, Ordered {

    @Override
    public int getOrder() {
        return Ordered.HIGHEST_PRECEDENCE;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        String existingCid = exchange.getRequest().getHeaders().getFirst(HeaderConstants.CORRELATION_ID);
        String correlationId = (existingCid == null || existingCid.isBlank())
                ? UUID.randomUUID().toString()
                : existingCid.trim();

        ServerHttpRequest.Builder reqBuilder = exchange.getRequest().mutate()
                .header(HeaderConstants.CORRELATION_ID, correlationId);

        String xff = exchange.getRequest().getHeaders().getFirst(HeaderConstants.FORWARDED_FOR);
        if (xff == null || xff.isBlank()) {
            InetSocketAddress remote = exchange.getRequest().getRemoteAddress();
            if (remote != null && remote.getAddress() != null) {
                reqBuilder.header(HeaderConstants.FORWARDED_FOR, remote.getAddress().getHostAddress());
            }
        }

        exchange.getResponse().getHeaders().set(HeaderConstants.CORRELATION_ID, correlationId);
        return chain.filter(exchange.mutate().request(reqBuilder.build()).build());
    }
}

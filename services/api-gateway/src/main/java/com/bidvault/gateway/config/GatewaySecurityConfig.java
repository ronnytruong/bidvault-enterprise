package com.bidvault.gateway.config;

import com.bidvault.common.web.constant.HeaderConstants;
import com.bidvault.common.web.exception.CommonErrorCode;
import com.bidvault.gateway.exception.GatewayExceptionHandler;
import org.springframework.cloud.gateway.filter.ratelimit.KeyResolver;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.core.convert.converter.Converter;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.config.annotation.web.reactive.EnableWebFluxSecurity;
import org.springframework.security.config.web.server.ServerHttpSecurity;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.web.server.SecurityWebFilterChain;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.util.List;

@Configuration
@EnableWebFluxSecurity
public class GatewaySecurityConfig {

    @Bean
    public SecurityWebFilterChain springSecurityFilterChain(
            ServerHttpSecurity http,
            GatewayExceptionHandler gatewayExceptionHandler
    ) {
        return http
                .csrf(ServerHttpSecurity.CsrfSpec::disable)
                .authorizeExchange(exchanges -> exchanges
                        .pathMatchers(HttpMethod.GET, "/.well-known/jwks.json", "/api/v1/time", "/actuator/health").permitAll()
                        .pathMatchers("/ws/**").permitAll()
                        .pathMatchers(HttpMethod.POST,
                                "/api/v1/auth/register",
                                "/api/v1/auth/login",
                                "/api/v1/auth/refresh",
                                "/api/v1/auth/logout"
                        ).permitAll()
                        .pathMatchers(HttpMethod.GET, "/api/v1/auctions/**").permitAll()
                        .pathMatchers("/api/v1/admin/**").hasRole("ADMIN")
                        .anyExchange().authenticated()
                )
                .exceptionHandling(eh -> eh
                        .authenticationEntryPoint((exchange, ex) ->
                                gatewayExceptionHandler.writeError(exchange, CommonErrorCode.UNAUTHORIZED))
                        .accessDeniedHandler((exchange, ex) ->
                                gatewayExceptionHandler.writeError(exchange, CommonErrorCode.FORBIDDEN))
                )
                .oauth2ResourceServer(oauth2 -> oauth2
                        .authenticationEntryPoint((exchange, ex) ->
                                gatewayExceptionHandler.writeError(exchange, CommonErrorCode.UNAUTHORIZED))
                        .jwt(jwt -> jwt.jwtAuthenticationConverter(jwtConverter()))
                )
                .build();
    }

    @Bean
    public Converter<Jwt, Mono<AbstractAuthenticationToken>> jwtConverter() {
        return jwt -> {
            String role = jwt.getClaimAsString("role");
            List<SimpleGrantedAuthority> authorities = role == null
                    ? List.of()
                    : List.of(new SimpleGrantedAuthority("ROLE_" + role));
            return Mono.just(new JwtAuthenticationToken(jwt, authorities));
        };
    }

    @Bean
    public KeyResolver bidRateLimitKeyResolver() {
        return exchange -> exchange.getPrincipal()
                .map(principal -> "bid:" + principal.getName() + ":" + resolveClientIp(exchange))
                .defaultIfEmpty("bid:anon:" + resolveClientIp(exchange));
    }

    @Bean
    @Primary
    public KeyResolver readRateLimitKeyResolver() {
        return exchange -> exchange.getPrincipal()
                .map(principal -> "read:" + principal.getName())
                .defaultIfEmpty("read:ip:" + resolveClientIp(exchange));
    }

    private static String resolveClientIp(ServerWebExchange exchange) {
        String xff = exchange.getRequest().getHeaders().getFirst(HeaderConstants.FORWARDED_FOR);
        if (xff != null && !xff.isBlank()) {
            return xff.split(",")[0].trim();
        }
        return exchange.getRequest().getRemoteAddress() != null
                ? exchange.getRequest().getRemoteAddress().getAddress().getHostAddress()
                : "unknown";
    }
}

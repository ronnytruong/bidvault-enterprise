package com.bidvault.gateway.controller;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

import java.util.Map;

@RestController
public class TimeController {

    @GetMapping("/api/v1/time")
    public Mono<Map<String, Long>> serverTime() {
        return Mono.just(Map.of("serverTimeMs", System.currentTimeMillis()));
    }
}

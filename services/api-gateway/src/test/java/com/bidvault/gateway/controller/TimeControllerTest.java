package com.bidvault.gateway.controller;

import org.junit.jupiter.api.Test;
import reactor.test.StepVerifier;

import static org.assertj.core.api.Assertions.assertThat;

class TimeControllerTest {

    @Test
    void returnsCurrentServerTimestampMillis() {
        TimeController controller = new TimeController();
        long before = System.currentTimeMillis();

        StepVerifier.create(controller.serverTime())
                .assertNext(body -> assertThat(body.get("serverTimeMs")).isGreaterThanOrEqualTo(before))
                .verifyComplete();
    }
}

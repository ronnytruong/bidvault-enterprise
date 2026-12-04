package com.bidvault.gateway.exception;

import com.bidvault.common.web.constant.HeaderConstants;
import com.bidvault.common.web.exception.BidVaultException;
import com.bidvault.common.web.exception.CommonErrorCode;
import com.bidvault.common.web.i18n.ErrorMessageResolver;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.Test;
import org.springframework.context.support.ResourceBundleMessageSource;
import org.springframework.http.HttpStatus;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import reactor.test.StepVerifier;

import static org.assertj.core.api.Assertions.assertThat;

class GatewayExceptionHandlerTest {

    private final ObjectMapper objectMapper = new ObjectMapper()
            .registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

    @Test
    void rendersLocalizedVietnameseAndEnglishApiErrorPayloads() throws Exception {
        ResourceBundleMessageSource ms = new ResourceBundleMessageSource();
        ms.setBasename("common-messages");
        ms.setDefaultEncoding("UTF-8");

        GatewayExceptionHandler handler = new GatewayExceptionHandler(new ErrorMessageResolver(ms), objectMapper);

        MockServerWebExchange viExchange = MockServerWebExchange.from(
                MockServerHttpRequest.post("/api/v1/auctions/1/bids")
                        .header("Accept-Language", "vi")
                        .header(HeaderConstants.CORRELATION_ID, "cid-gw-vi")
                        .build()
        );

        StepVerifier.create(handler.handle(viExchange, new BidVaultException(CommonErrorCode.MISSING_DEVICE_FINGERPRINT)))
                .verifyComplete();

        assertThat(viExchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        JsonNode json = objectMapper.readTree(viExchange.getResponse().getBodyAsString().block());
        assertThat(json.get("errorCode").asText()).isEqualTo("AUTH_001");
        assertThat(json.get("correlationId").asText()).isEqualTo("cid-gw-vi");
        assertThat(json.get("message").asText()).isEqualTo("Thiếu hoặc sai định dạng header X-Device-Fingerprint (1-128 ký tự)");

        MockServerWebExchange enExchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/api/v1/wallets/me").build()
        );
        StepVerifier.create(handler.handle(enExchange, new RuntimeException("boom"))).verifyComplete();

        assertThat(enExchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
        JsonNode errJson = objectMapper.readTree(enExchange.getResponse().getBodyAsString().block());
        assertThat(errJson.get("errorCode").asText()).isEqualTo("SYS_002");
    }
}

package com.bidvault.common.web.exception;

import com.bidvault.common.web.constant.HeaderConstants;
import com.bidvault.common.web.i18n.ErrorMessageResolver;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.support.ResourceBundleMessageSource;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class BaseGlobalExceptionHandlerTest {

    private MockMvc mockMvc;

    @RestController
    static class DummyController {
        @GetMapping("/boom")
        void boom() {
            throw new BidVaultException(CommonErrorCode.ACCOUNT_BLOCKED);
        }

        @PostMapping("/validate")
        void validate(@Valid @RequestBody DummyPayload payload) {
        }
    }

    record DummyPayload(@NotBlank String name) {
    }

    @RestControllerAdvice
    static class TestAdvice extends BaseGlobalExceptionHandler {
        TestAdvice(ErrorMessageResolver resolver) {
            super(resolver);
        }
    }

    @BeforeEach
    void setUp() {
        ResourceBundleMessageSource ms = new ResourceBundleMessageSource();
        ms.setBasename("common-messages");
        ms.setDefaultEncoding("UTF-8");

        mockMvc = MockMvcBuilders.standaloneSetup(new DummyController())
                .setControllerAdvice(new TestAdvice(new ErrorMessageResolver(ms)))
                .build();
    }

    @Test
    void translatesBidVaultExceptionUsingAcceptLanguage() throws Exception {
        mockMvc.perform(get("/boom")
                        .header("Accept-Language", "vi")
                        .header(HeaderConstants.CORRELATION_ID, "cid-1"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("AUTH_007"))
                .andExpect(jsonPath("$.correlationId").value("cid-1"))
                .andExpect(jsonPath("$.message").value("Tài khoản đã bị thu hồi quyền truy cập"));
    }

    @Test
    void handlesValidationErrorsWithCommonSys001() throws Exception {
        mockMvc.perform(post("/validate")
                        .header("Accept-Language", "en")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("SYS_001"));
    }
}

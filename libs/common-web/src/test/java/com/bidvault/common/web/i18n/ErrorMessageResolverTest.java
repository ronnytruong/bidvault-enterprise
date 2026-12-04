package com.bidvault.common.web.i18n;

import com.bidvault.common.web.exception.CommonErrorCode;
import org.junit.jupiter.api.Test;

import java.util.Locale;

import static org.assertj.core.api.Assertions.assertThat;

class ErrorMessageResolverTest {

    @Test
    void resolvesEnglishAndVietnameseYamlMessagesAndFallsBackWhenNoMessageSource() {
        YamlMessageSource ms = new YamlMessageSource("common-messages");
        ErrorMessageResolver resolver = new ErrorMessageResolver(ms);

        assertThat(resolver.resolve(CommonErrorCode.MISSING_DEVICE_FINGERPRINT, Locale.ENGLISH))
                .isEqualTo("Header X-Device-Fingerprint is required (1-128 chars)");
        assertThat(resolver.resolve(CommonErrorCode.MISSING_DEVICE_FINGERPRINT, Locale.forLanguageTag("vi")))
                .contains("X-Device-Fingerprint")
                .contains("Thiếu");

        assertThat(resolver.resolve(CommonErrorCode.VALIDATION_ERROR, Locale.forLanguageTag("vi-VN"), "email invalid"))
                .isEqualTo("Dữ liệu không hợp lệ: email invalid");

        ErrorMessageResolver noSource = new ErrorMessageResolver(null);
        assertThat(noSource.resolve(CommonErrorCode.VALIDATION_ERROR, Locale.ENGLISH, "bad field"))
                .isEqualTo("Validation failed: bad field");
    }
}

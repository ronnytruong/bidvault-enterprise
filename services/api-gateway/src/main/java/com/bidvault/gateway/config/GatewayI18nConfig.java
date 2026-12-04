package com.bidvault.gateway.config;

import com.bidvault.common.web.i18n.ErrorMessageResolver;
import com.bidvault.common.web.i18n.YamlMessageSource;
import org.springframework.context.MessageSource;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class GatewayI18nConfig {

    @Bean
    public MessageSource messageSource() {
        return new YamlMessageSource("common-messages");
    }

    @Bean
    public ErrorMessageResolver errorMessageResolver(MessageSource messageSource) {
        return new ErrorMessageResolver(messageSource);
    }
}

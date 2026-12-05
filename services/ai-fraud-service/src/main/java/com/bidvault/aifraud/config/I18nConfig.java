package com.bidvault.aifraud.config;

import com.bidvault.common.web.i18n.ErrorMessageResolver;
import com.bidvault.common.web.i18n.YamlMessageSource;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.MessageSource;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
@EnableConfigurationProperties(SearchProperties.class)
public class I18nConfig {

    @Bean
    public MessageSource messageSource() {
        return new YamlMessageSource("messages", "common-messages");
    }

    @Bean
    public ErrorMessageResolver errorMessageResolver(MessageSource messageSource) {
        return new ErrorMessageResolver(messageSource);
    }
}

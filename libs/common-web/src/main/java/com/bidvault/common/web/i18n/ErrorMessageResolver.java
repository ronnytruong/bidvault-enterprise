package com.bidvault.common.web.i18n;

import com.bidvault.common.web.exception.ErrorDescriptor;
import org.springframework.context.MessageSource;

import java.text.MessageFormat;
import java.util.Locale;

/**
 * Resolves localized error messages using Spring MessageSource with graceful fallback.
 */
public class ErrorMessageResolver {

    private final MessageSource messageSource;

    public ErrorMessageResolver(MessageSource messageSource) {
        this.messageSource = messageSource;
    }

    public String resolve(ErrorDescriptor descriptor, Locale locale, Object... args) {
        Locale targetLocale = locale != null ? locale : Locale.ENGLISH;
        String fallback = formatFallback(descriptor.defaultMessage(), args);
        if (messageSource == null) {
            return fallback;
        }
        return messageSource.getMessage(descriptor.messageKey(), args, fallback, targetLocale);
    }

    private static String formatFallback(String pattern, Object... args) {
        if (args == null || args.length == 0) {
            return pattern;
        }
        return new MessageFormat(pattern, Locale.ENGLISH).format(args);
    }
}

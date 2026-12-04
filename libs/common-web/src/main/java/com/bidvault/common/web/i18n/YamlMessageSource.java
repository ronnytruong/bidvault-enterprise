package com.bidvault.common.web.i18n;

import org.springframework.beans.factory.config.YamlPropertiesFactoryBean;
import org.springframework.context.support.AbstractMessageSource;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.core.io.support.ResourcePatternResolver;

import java.io.IOException;
import java.text.MessageFormat;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Spring MessageSource backed by YAML (.yml / .yaml) resource bundles on the classpath.
 */
public class YamlMessageSource extends AbstractMessageSource {

    private static final List<String> EXTENSIONS = List.of(".yml", ".yaml");

    private final List<String> basenames;
    private final ResourcePatternResolver resourceResolver = new PathMatchingResourcePatternResolver();
    private final Map<String, Properties> propertiesBySuffix = new ConcurrentHashMap<>();

    public YamlMessageSource(String... basenames) {
        this.basenames = basenames == null ? List.of() : List.of(basenames);
    }

    @Override
    protected String resolveCodeWithoutArguments(String code, Locale locale) {
        for (String suffix : candidateSuffixes(locale)) {
            String value = loadSuffixProperties(suffix).getProperty(code);
            if (value != null) {
                return value;
            }
        }
        return null;
    }

    @Override
    protected MessageFormat resolveCode(String code, Locale locale) {
        String pattern = resolveCodeWithoutArguments(code, locale);
        return pattern != null ? createMessageFormat(pattern, locale) : null;
    }

    private Properties loadSuffixProperties(String suffix) {
        return propertiesBySuffix.computeIfAbsent(suffix, this::readYamlProperties);
    }

    private Properties readYamlProperties(String suffix) {
        List<Resource> resources = new ArrayList<>();
        // Load in reverse basename order so earlier basenames override later ones (matching Spring ResourceBundleMessageSource).
        for (int i = basenames.size() - 1; i >= 0; i--) {
            String base = basenames.get(i).trim();
            if (base.isEmpty()) {
                continue;
            }
            for (String ext : EXTENSIONS) {
                String pattern = "classpath*:" + base + suffix + ext;
                try {
                    for (Resource res : resourceResolver.getResources(pattern)) {
                        if (res.exists()) {
                            resources.add(res);
                        }
                    }
                } catch (IOException ignored) {
                    // Skip unreadable classpath patterns for optional locale files.
                }
            }
        }

        if (resources.isEmpty()) {
            return new Properties();
        }
        YamlPropertiesFactoryBean factory = new YamlPropertiesFactoryBean();
        factory.setResources(resources.toArray(Resource[]::new));
        Properties loaded = factory.getObject();
        return loaded != null ? loaded : new Properties();
    }

    private static List<String> candidateSuffixes(Locale locale) {
        List<String> suffixes = new ArrayList<>(3);
        if (locale != null && !locale.getLanguage().isEmpty()) {
            if (!locale.getCountry().isEmpty()) {
                suffixes.add("_" + locale.getLanguage() + "_" + locale.getCountry());
            }
            suffixes.add("_" + locale.getLanguage());
        }
        suffixes.add("");
        return suffixes;
    }
}

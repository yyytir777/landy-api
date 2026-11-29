package com.landy.core.auth.infra.jwt;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.MutablePropertySources;
import org.springframework.core.env.PropertySourcesPropertyResolver;
import org.springframework.core.io.ClassPathResource;

class JwtProductionPolicyConfigTest {

    private static final long FOURTEEN_DAYS_MILLIS = 1_209_600_000L;
    private static final long SIXTY_DAYS_MILLIS = 5_184_000_000L;

    @Test
    void productionDefaultsToSixtyDays() throws IOException {
        PropertySourcesPropertyResolver resolver = productionResolver(Map.of());

        assertThat(resolver.getProperty("jwt.refresh", Long.class)).isEqualTo(SIXTY_DAYS_MILLIS);
    }

    @Test
    void productionRefreshValidityCanBeOverridden() throws IOException {
        PropertySourcesPropertyResolver resolver =
                productionResolver(Map.of("JWT_REFRESH_VALIDITY_MILLIS", FOURTEEN_DAYS_MILLIS));

        assertThat(resolver.getProperty("jwt.refresh", Long.class)).isEqualTo(FOURTEEN_DAYS_MILLIS);
    }

    private PropertySourcesPropertyResolver productionResolver(Map<String, Object> environment) throws IOException {
        YamlPropertySourceLoader loader = new YamlPropertySourceLoader();
        MutablePropertySources propertySources = new MutablePropertySources();
        propertySources.addFirst(new MapPropertySource("test-environment", environment));
        loader.load("application-prod", new ClassPathResource("application-prod.yml"))
                .forEach(propertySources::addLast);
        loader.load("runtime", new ClassPathResource("landy-runtime.yml")).forEach(propertySources::addLast);
        return new PropertySourcesPropertyResolver(propertySources);
    }
}

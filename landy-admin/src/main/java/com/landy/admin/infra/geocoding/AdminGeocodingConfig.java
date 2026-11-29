package com.landy.admin.infra.geocoding;

import java.net.http.HttpClient;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
public class AdminGeocodingConfig {
    @Bean(defaultCandidate = false, destroyMethod = "close")
    public HttpClient adminNaverGeocodingHttpClient(AdminGeocodingProperties properties) {
        return HttpClient.newBuilder()
                .connectTimeout(properties.getConnectTimeout())
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
    }
}

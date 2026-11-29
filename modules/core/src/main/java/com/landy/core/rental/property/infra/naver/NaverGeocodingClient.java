package com.landy.core.rental.property.infra.naver;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import com.landy.core.rental.property.domain.vo.GeocodingResult;
import com.landy.core.rental.property.implementation.GeocodingClient;

/** 네이버가 찾은 단일 주소의 WGS84 좌표만 채택하며 조회 결과를 저장하거나 재시도하지 않는다. */
@Component
public class NaverGeocodingClient implements GeocodingClient {

    private static final Logger log = LoggerFactory.getLogger(NaverGeocodingClient.class);
    private static final int MAX_RESPONSE_BYTES = 1_048_576;

    private final RestClient restClient;
    private final ObjectMapper objectMapper;
    private final String clientId;
    private final String clientSecret;

    public NaverGeocodingClient(
            @Qualifier("naverGeocodingRestClient") RestClient restClient,
            ObjectMapper objectMapper,
            @Value("${property.geocoding.client-id:}") String clientId,
            @Value("${property.geocoding.client-secret:}") String clientSecret) {
        this.restClient = restClient;
        this.objectMapper = objectMapper;
        this.clientId = clientId;
        this.clientSecret = clientSecret;
    }

    @Override
    public GeocodingResult locate(String address) {
        if (clientId.isBlank() || clientSecret.isBlank()) return failed("GEOCODING_KEY_MISSING");
        if (address == null || address.isBlank()) return failed("EMPTY_RESULT");

        try {
            byte[] body = restClient
                    .get()
                    .uri(uriBuilder -> uriBuilder
                            .path("/map-geocode/v2/geocode")
                            .queryParam("query", "{address}")
                            .queryParam("count", 2)
                            .build(address))
                    .header("x-ncp-apigw-api-key-id", clientId)
                    .header("x-ncp-apigw-api-key", clientSecret)
                    .accept(MediaType.APPLICATION_JSON)
                    .exchange((request, response) -> {
                        if (!response.getStatusCode().is2xxSuccessful()) throw new GeocodingFailure("HTTP_ERROR");
                        byte[] responseBody = response.getBody().readNBytes(MAX_RESPONSE_BYTES + 1);
                        if (responseBody.length > MAX_RESPONSE_BYTES) throw new GeocodingFailure("INVALID_RESPONSE");
                        return responseBody;
                    });
            JsonNode response = objectMapper.readTree(body);
            return parseResponse(response);
        } catch (GeocodingFailure failure) {
            return failed(failure.reason);
        } catch (ResourceAccessException failure) {
            return failed("NETWORK_ERROR");
        } catch (RuntimeException failure) {
            return failed("INVALID_RESPONSE");
        }
    }

    private GeocodingResult parseResponse(JsonNode response) {
        if (response == null || !response.isObject() || !response.path("status").isTextual()) {
            return failed("INVALID_RESPONSE");
        }
        if (!"OK".equals(response.path("status").asText())) return failed("PROVIDER_ERROR");

        JsonNode totalCount = response.path("meta").path("totalCount");
        JsonNode addresses = response.path("addresses");
        if (!totalCount.isIntegralNumber()
                || !totalCount.canConvertToInt()
                || totalCount.intValue() < 0
                || !addresses.isArray()) {
            return failed("INVALID_RESPONSE");
        }
        int count = totalCount.intValue();
        if (count > 1 || addresses.size() > 1) return failed("AMBIGUOUS_ADDRESS");
        if (count != addresses.size()) return failed("INVALID_RESPONSE");
        if (count == 0) return failed("EMPTY_RESULT");

        JsonNode address = addresses.get(0);
        if (!address.path("x").isTextual() || !address.path("y").isTextual()) {
            return failed("INVALID_COORDINATES");
        }
        try {
            double longitude = Double.parseDouble(address.path("x").asText());
            double latitude = Double.parseDouble(address.path("y").asText());
            return GeocodingResult.success(latitude, longitude);
        } catch (IllegalArgumentException failure) {
            return failed("INVALID_COORDINATES");
        }
    }

    private GeocodingResult failed(String reason) {
        // 요청 주소·인증키·공급자 본문이 포함될 수 있으므로 예외 원문을 기록하지 않는다.
        log.warn("Naver geocoding failed: reason={}", reason);
        return GeocodingResult.failed(reason);
    }

    private static final class GeocodingFailure extends RuntimeException {

        private final String reason;

        private GeocodingFailure(String reason) {
            super(reason, null, false, false);
            this.reason = reason;
        }
    }
}

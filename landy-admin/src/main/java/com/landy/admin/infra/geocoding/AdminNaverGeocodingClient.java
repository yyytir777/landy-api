package com.landy.admin.infra.geocoding;

import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import com.landy.admin.domain.vo.AdminGeocodingResult;

/** 관리자 소량 조회 전용 클라이언트다. 조회 결과를 저장하거나 재시도하지 않는다. */
@Component
public class AdminNaverGeocodingClient {
    private static final Logger log = LoggerFactory.getLogger(AdminNaverGeocodingClient.class);
    private static final int MAX_RESPONSE_BYTES = 1_048_576;

    private final HttpClient httpClient;
    private final ObjectMapper objectMapper;
    private final AdminGeocodingProperties adminGeocodingProperties;
    private final URI baseUri;

    @Autowired
    public AdminNaverGeocodingClient(
            @Qualifier("adminNaverGeocodingHttpClient") HttpClient httpClient,
            ObjectMapper objectMapper,
            AdminGeocodingProperties adminGeocodingProperties) {
        this(httpClient, objectMapper, adminGeocodingProperties, URI.create("https://maps.apigw.ntruss.com"));
    }

    AdminNaverGeocodingClient(
            HttpClient httpClient,
            ObjectMapper objectMapper,
            AdminGeocodingProperties adminGeocodingProperties,
            URI baseUri) {
        this.httpClient = httpClient;
        this.objectMapper = objectMapper;
        this.adminGeocodingProperties = adminGeocodingProperties;
        this.baseUri = baseUri;
    }

    public boolean hasCredentials() {
        return adminGeocodingProperties.getClientId() != null
                && !adminGeocodingProperties.getClientId().isBlank()
                && adminGeocodingProperties.getClientSecret() != null
                && !adminGeocodingProperties.getClientSecret().isBlank();
    }

    public AdminGeocodingResult locate(String address) {
        if (!hasCredentials()) return failed("GEOCODING_KEY_MISSING");
        if (address == null || address.isBlank()) return failed("EMPTY_RESULT");

        byte[] body;
        CompletableFuture<HttpResponse<byte[]>> response = null;
        try {
            URI uri = baseUri.resolve(
                    "/map-geocode/v2/geocode?query=" + URLEncoder.encode(address, StandardCharsets.UTF_8) + "&count=2");
            HttpRequest request = HttpRequest.newBuilder(uri)
                    .timeout(adminGeocodingProperties.getRequestTimeout())
                    .header("x-ncp-apigw-api-key-id", adminGeocodingProperties.getClientId())
                    .header("x-ncp-apigw-api-key", adminGeocodingProperties.getClientSecret())
                    .header("Accept", "application/json")
                    .GET()
                    .build();
            // 호출 흐름은 동기지만 JDK 25의 HttpRequest.timeout만으로는 헤더 수신 후 본문 지연을 제한하지 못한다.
            // 이 BodySubscriber는 전체 본문 수신 후 Future를 완료하므로 sendAsync + get(timeout)으로
            // 본문까지 포함한 대기 시간을 제한한다. 시간 초과 시 아래에서 cancel(true)로 요청 취소를 시도한다.
            response = httpClient.sendAsync(
                    request,
                    info -> new BoundedBodySubscriber(
                            info.statusCode() >= 200 && info.statusCode() < 300 ? null : "HTTP_ERROR"));
            body = response.get(adminGeocodingProperties.getRequestTimeout().toNanos(), TimeUnit.NANOSECONDS)
                    .body();
        } catch (TimeoutException failure) {
            if (response != null) response.cancel(true);
            return failed("NETWORK_ERROR");
        } catch (InterruptedException failure) {
            if (response != null) response.cancel(true);
            Thread.currentThread().interrupt();
            return failed("NETWORK_ERROR");
        } catch (ExecutionException failure) {
            Throwable cause = failure.getCause();
            while (cause != null) {
                if (cause instanceof GeocodingFailure geocodingFailure) return failed(geocodingFailure.reason);
                cause = cause.getCause();
            }
            return failed("NETWORK_ERROR");
        } catch (RuntimeException failure) {
            return failed("NETWORK_ERROR");
        }
        try {
            return parseResponse(objectMapper.readTree(body));
        } catch (RuntimeException failure) {
            return failed("INVALID_RESPONSE");
        }
    }

    private AdminGeocodingResult parseResponse(JsonNode response) {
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
            return AdminGeocodingResult.success(latitude, longitude);
        } catch (IllegalArgumentException failure) {
            return failed("INVALID_COORDINATES");
        }
    }

    private AdminGeocodingResult failed(String reason) {
        // 주소·인증키·공급자 본문을 포함할 수 있는 예외 원문은 남기지 않는다.
        log.warn("Admin Naver geocoding failed: reason={}", reason);
        return AdminGeocodingResult.failed(reason);
    }

    /** 본문을 메모리에 무제한 적재하지 않고 상한을 넘는 즉시 upstream 구독을 취소한다. */
    private static final class BoundedBodySubscriber implements HttpResponse.BodySubscriber<byte[]> {
        private final CompletableFuture<byte[]> body = new CompletableFuture<>();
        private final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        private final String rejectedReason;
        private Flow.Subscription subscription;

        private BoundedBodySubscriber(String rejectedReason) {
            this.rejectedReason = rejectedReason;
        }

        @Override
        public CompletionStage<byte[]> getBody() {
            return body;
        }

        @Override
        public void onSubscribe(Flow.Subscription subscription) {
            this.subscription = subscription;
            if (rejectedReason != null) {
                subscription.cancel();
                body.completeExceptionally(new GeocodingFailure(rejectedReason));
            } else {
                subscription.request(1);
            }
        }

        @Override
        public void onNext(List<ByteBuffer> buffers) {
            for (ByteBuffer buffer : buffers) {
                if (buffer.remaining() > MAX_RESPONSE_BYTES - bytes.size()) {
                    subscription.cancel();
                    body.completeExceptionally(new GeocodingFailure("INVALID_RESPONSE"));
                    return;
                }
                byte[] chunk = new byte[buffer.remaining()];
                buffer.get(chunk);
                bytes.writeBytes(chunk);
            }
            subscription.request(1);
        }

        @Override
        public void onError(Throwable failure) {
            body.completeExceptionally(failure);
        }

        @Override
        public void onComplete() {
            body.complete(bytes.toByteArray());
        }
    }

    private static final class GeocodingFailure extends RuntimeException {
        private final String reason;

        private GeocodingFailure(String reason) {
            super(reason, null, false, false);
            this.reason = reason;
        }
    }
}

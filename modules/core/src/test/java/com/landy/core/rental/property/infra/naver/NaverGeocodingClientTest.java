package com.landy.core.rental.property.infra.naver;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.anything;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.net.SocketTimeoutException;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import tools.jackson.databind.json.JsonMapper;

import com.landy.core.rental.property.domain.vo.GeocodingResult;

class NaverGeocodingClientTest {

    private static final String ADDRESS = "서울 종로구 세종대로 1";
    private static final String ROW = """
            {"roadAddress":"서울특별시 종로구 세종대로 1","jibunAddress":"서울특별시 종로구 세종로 1",
             "englishAddress":"1, Sejong-daero, Jongno-gu, Seoul","addressElements":[],
             "x":"126.9783882","y":"37.5666103","distance":0.0}
            """;

    private final RestClient.Builder builder = RestClient.builder().baseUrl("https://maps.apigw.ntruss.com");
    private final MockRestServiceServer server =
            MockRestServiceServer.bindTo(builder).build();
    private final NaverGeocodingClient client = new NaverGeocodingClient(
            builder.build(), JsonMapper.builder().build(), "private-client-id", "private-client-secret");

    @AfterEach
    void verifiesRequestsWereConsumedExactlyOnce() {
        server.verify();
    }

    @Test
    void encodesKoreanQueryAuthenticatesInHeadersAndReadsLongitudeLatitudeAxes() {
        server.expect(
                        requestTo(
                                "https://maps.apigw.ntruss.com/map-geocode/v2/geocode"
                                        + "?query=%EC%84%9C%EC%9A%B8%20%EC%A2%85%EB%A1%9C%EA%B5%AC%20%EC%84%B8%EC%A2%85%EB%8C%80%EB%A1%9C%201&count=2"))
                .andExpect(method(HttpMethod.GET))
                .andExpect(header("x-ncp-apigw-api-key-id", "private-client-id"))
                .andExpect(header("x-ncp-apigw-api-key", "private-client-secret"))
                .andExpect(header("Accept", "application/json"))
                .andRespond(withSuccess(response("OK", 1, "[" + ROW + "]"), MediaType.APPLICATION_JSON));

        GeocodingResult location = client.locate(ADDRESS);

        assertThat(location.failure()).isNull();
        assertThat(location.latitude()).isEqualTo(37.5666103);
        assertThat(location.longitude()).isEqualTo(126.9783882);
    }

    @ParameterizedTest
    @CsvSource(value = {"'',secret", "id,''", "' ',secret", "id,' '", "'',''"})
    void missingEitherCredentialDoesNotSendRequest(String clientId, String clientSecret) {
        NaverGeocodingClient missingKeyClient =
                new NaverGeocodingClient(builder.build(), JsonMapper.builder().build(), clientId, clientSecret);

        assertFailure(missingKeyClient.locate(ADDRESS), "GEOCODING_KEY_MISSING");
    }

    @ParameterizedTest
    @CsvSource({
        "INVALID_REQUEST,0,PROVIDER_ERROR",
        "OK,0,EMPTY_RESULT",
        "OK,2,AMBIGUOUS_ADDRESS",
        "OK,9,AMBIGUOUS_ADDRESS"
    })
    void rejectsProviderErrorsEmptyAndMultipleMatches(String status, int count, String expected) {
        String rows = count == 0 ? "[]" : "[" + ROW + "," + ROW + "]";
        server.expect(anything()).andRespond(withSuccess(response(status, count, rows), MediaType.APPLICATION_JSON));

        assertFailure(client.locate(ADDRESS), expected);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "private-client-secret invalid json",
                "null",
                "{}",
                "{\"status\":\"OK\",\"addresses\":[]}",
                "{\"status\":\"OK\",\"meta\":{\"totalCount\":-1},\"addresses\":[]}",
                "{\"status\":\"OK\",\"meta\":{\"totalCount\":1.5},\"addresses\":[]}",
                "{\"status\":\"OK\",\"meta\":{\"totalCount\":\"1\"},\"addresses\":[]}",
                "{\"status\":\"OK\",\"meta\":{\"totalCount\":1},\"addresses\":[]}",
                "{\"status\":\"OK\",\"meta\":{\"totalCount\":0},\"addresses\":[{}]}",
                "{\"status\":\"OK\",\"meta\":{\"totalCount\":1},\"addresses\":{\"x\":\"127\",\"y\":\"37\"}}"
            })
    void rejectsMalformedOrInconsistentResponse(String body) {
        server.expect(anything()).andRespond(withSuccess(body, MediaType.APPLICATION_JSON));

        assertFailure(client.locate(ADDRESS), "INVALID_RESPONSE");
    }

    @Test
    void neverChoosesFirstRowWhenReportedCountIsInconsistent() {
        server.expect(anything())
                .andRespond(withSuccess(response("OK", 1, "[" + ROW + "," + ROW + "]"), MediaType.APPLICATION_JSON));

        assertFailure(client.locate(ADDRESS), "AMBIGUOUS_ADDRESS");
    }

    @ParameterizedTest
    @CsvSource({
        "NaN,37",
        "Infinity,37",
        "126,NaN",
        "126,Infinity",
        "0,0",
        "122.99,37",
        "133.01,37",
        "126,31.99",
        "126,40.01",
        "37,126",
        "not-a-number,37",
        "126,not-a-number"
    })
    void rejectsNonNumericNonFiniteSwappedAndOutOfCountryCoordinates(String longitude, String latitude) {
        String row = "{\"x\":\"" + longitude + "\",\"y\":\"" + latitude + "\"}";
        server.expect(anything())
                .andRespond(withSuccess(response("OK", 1, "[" + row + "]"), MediaType.APPLICATION_JSON));

        assertFailure(client.locate(ADDRESS), "INVALID_COORDINATES");
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"x\":null,\"y\":\"37\"}", "{\"x\":\"126\",\"y\":{}}"})
    void rejectsMissingOrInvalidCoordinateFields(String row) {
        server.expect(anything())
                .andRespond(withSuccess(response("OK", 1, "[" + row + "]"), MediaType.APPLICATION_JSON));

        assertFailure(client.locate(ADDRESS), "INVALID_COORDINATES");
    }

    @Test
    void rejectsHttpFailureWithoutRetryingOrExposingProviderPayload() {
        server.expect(anything())
                .andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE).body("private-client-secret provider detail"));

        assertFailure(client.locate(ADDRESS), "HTTP_ERROR");
    }

    @Test
    void convertsTimeoutToSafeFailureWithoutRetrying() {
        server.expect(anything())
                .andRespond(withException(new SocketTimeoutException("private-client-secret transport detail")));

        assertFailure(client.locate(ADDRESS), "NETWORK_ERROR");
    }

    @Test
    void refusesResponseLargerThanOneMebibyte() {
        String oversized = response("OK", 1, "[" + ROW + "]") + " ".repeat(1_048_576);
        server.expect(anything()).andRespond(withSuccess(oversized, MediaType.APPLICATION_JSON));

        assertFailure(client.locate(ADDRESS), "INVALID_RESPONSE");
    }

    @Test
    void logsOnlySafeReasonWhenProviderPayloadOrExceptionContainsCredentialsAndAddress() {
        String sensitiveDetail = "private-client-secret " + ADDRESS;
        server.expect(anything()).andRespond(withSuccess(sensitiveDetail, MediaType.APPLICATION_JSON));
        server.expect(anything()).andRespond(withException(new SocketTimeoutException(sensitiveDetail)));
        Logger logger = (Logger) LoggerFactory.getLogger(NaverGeocodingClient.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            assertFailure(client.locate(ADDRESS), "INVALID_RESPONSE");
            assertFailure(client.locate(ADDRESS), "NETWORK_ERROR");
        } finally {
            logger.detachAppender(appender);
            appender.stop();
        }

        assertThat(appender.list).hasSize(2).allSatisfy(event -> {
            assertThat(event.getFormattedMessage())
                    .doesNotContain("private-client-secret", "private-client-id", ADDRESS);
            assertThat(event.getThrowableProxy()).isNull();
        });
    }

    @Test
    void resultCannotContainFailureCoordinatesOrInvalidSuccessCoordinates() {
        assertThatIllegalArgumentException().isThrownBy(() -> new GeocodingResult(37.0, 127.0, "HTTP_ERROR"));
        assertThatIllegalArgumentException().isThrownBy(() -> GeocodingResult.success(Double.NaN, 127));
        assertThatIllegalArgumentException().isThrownBy(() -> GeocodingResult.success(37, 140));
        assertThatIllegalArgumentException().isThrownBy(() -> new GeocodingResult(null, null, null));
    }

    private static String response(String status, int count, String rows) {
        return "{\"status\":\"" + status + "\",\"meta\":{\"totalCount\":" + count
                + ",\"page\":1,\"count\":2},\"addresses\":" + rows + ",\"errorMessage\":\"\"}";
    }

    private static void assertFailure(GeocodingResult location, String expected) {
        assertThat(location.failure()).isEqualTo(expected);
        assertThat(location.latitude()).isNull();
        assertThat(location.longitude()).isNull();
    }
}

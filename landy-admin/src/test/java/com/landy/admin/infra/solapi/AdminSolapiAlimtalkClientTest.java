package com.landy.admin.infra.solapi;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.solapi.sdk.message.dto.request.SendRequestConfig;
import com.solapi.sdk.message.exception.SolapiEmptyResponseException;
import com.solapi.sdk.message.exception.SolapiMessageNotReceivedException;
import com.solapi.sdk.message.model.Message;
import com.solapi.sdk.message.model.MessageType;
import com.solapi.sdk.message.model.kakao.KakaoOption;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import com.landy.admin.application.dto.AdminAlimtalkDispatch;
import com.landy.admin.domain.type.AdminAlimtalkStatus;

/** SDK 직렬화·인증·승인 액션과 유료 POST 횟수를 기존 로컬 서버에서 검증한다. 외부 공급자는 호출하지 않는다. */
class AdminSolapiAlimtalkClientTest {

    private static final String CORRELATION_ID = "42";
    private static final String SEND_PATH = "/messages/v4/send-many/fast";

    private final ObjectMapper objectMapper = JsonMapper.builder().build();
    private final AtomicInteger requests = new AtomicInteger();
    private final AtomicReference<String> path = new AtomicReference<>();
    private final AtomicReference<String> authorization = new AtomicReference<>();
    private final Map<String, JsonNode> received = new ConcurrentHashMap<>();
    private HttpServer server;
    private AdminSolapiAlimtalkClient client;
    private AdminSolapiAlimtalkSender gateway;

    @BeforeEach
    void setUp() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.start();
        client = new AdminSolapiAlimtalkClient(
                "test-key",
                "test-secret",
                "http://127.0.0.1:" + server.getAddress().getPort(),
                objectMapper);
        gateway = new AdminSolapiAlimtalkSender(client, "test-key", "test-secret");
    }

    @AfterEach
    void tearDown() {
        server.stop(0);
    }

    @Test
    @DisplayName("SDK 직렬화·인증·기본형 제목 생략과 접수 응답을 유지한다")
    void preservesSdkWireContract() {
        acceptingProvider();

        assertThat(gateway.submit(dispatch(), CORRELATION_ID).status()).isEqualTo(AdminAlimtalkStatus.SENT);
        assertThat(requests.get()).isEqualTo(1);
        assertThat(path.get()).isEqualTo("POST " + SEND_PATH);
        assertThat(authorization.get()).startsWith("HMAC-SHA256 ").contains("Apikey=test-key");
        assertThat(received.get(CORRELATION_ID).toString())
                .contains(
                        "\"allowDuplicates\":false",
                        "\"showMessageList\":true",
                        "\"disableSms\":true",
                        "\"type\":\"ATA\"",
                        "\"country\":\"82\"",
                        "\"to\":\"01012345678\"",
                        "\"alimtalkId\":\"42\"");
        assertThat(kakaoOptions(CORRELATION_ID).has("title")).isFalse();
    }

    @Test
    @DisplayName("승인 제목·버튼·바로연결을 공식 wire 필드로 보내고 채널·템플릿·변수를 보존한다")
    void sendsApprovedTitleButtonsAndQuickReplies() {
        acceptingProvider();
        Map<String, Object> actions = templateOptions();

        assertThat(gateway.submit(dispatch("임대료 미납 안내", actions), CORRELATION_ID)
                        .status())
                .isEqualTo(AdminAlimtalkStatus.SENT);

        JsonNode options = kakaoOptions(CORRELATION_ID);
        assertThat(options.path("title").asString()).isEqualTo("임대료 미납 안내");
        assertThat(options.path("pfId").asString()).isEqualTo("pf-test");
        assertThat(options.path("templateId").asString()).isEqualTo("overdue-template");
        assertThat(options.path("variables").path("#{납부액}").asString()).isEqualTo("350,000");
        assertThat(options.path("variables").has("title")).isFalse();
        assertThat(options.path("buttons")).isEqualTo(objectMapper.valueToTree(actions.get("buttons")));
        assertThat(options.path("quickReplies")).isEqualTo(objectMapper.valueToTree(actions.get("quickReplies")));
        assertThat(requests.get()).isOne();
    }

    @Test
    @DisplayName("동시에 제출해도 요청별 제목·액션이 섞이지 않고 다음 기본형에는 제목이 없다")
    void keepsRequestMetadataIsolated() throws Exception {
        acceptingProvider();
        try (var executor = Executors.newFixedThreadPool(2)) {
            var first = executor.submit(() ->
                    gateway.submit(dispatch("첫 제목", templateOptions()), "first").status());
            var second = executor.submit(
                    () -> gateway.submit(dispatch("둘째 제목", Map.of()), "second").status());
            assertThat(first.get(10, TimeUnit.SECONDS)).isEqualTo(AdminAlimtalkStatus.SENT);
            assertThat(second.get(10, TimeUnit.SECONDS)).isEqualTo(AdminAlimtalkStatus.SENT);
        }
        assertThat(kakaoOptions("first").path("title").asString()).isEqualTo("첫 제목");
        assertThat(kakaoOptions("first").has("buttons")).isTrue();
        assertThat(kakaoOptions("second").path("title").asString()).isEqualTo("둘째 제목");
        assertThat(kakaoOptions("second").has("buttons")).isFalse();
        assertThat(gateway.submit(dispatch(), "basic").status()).isEqualTo(AdminAlimtalkStatus.SENT);
        assertThat(kakaoOptions("basic").has("title")).isFalse();
        assertThat(kakaoOptions("basic").has("buttons")).isFalse();
        assertThat(requests.get()).isEqualTo(3);
    }

    @Test
    @DisplayName("기존 2arg·3arg 제출도 각각 기본형·제목 있는 요청으로 동작한다")
    void keepsCompatibilitySendOverloads() throws Exception {
        acceptingProvider();
        client.send(message("two"), config());
        client.send(message("three"), config(), "기존 제목");
        assertThat(kakaoOptions("two").has("title")).isFalse();
        assertThat(kakaoOptions("three").path("title").asString()).isEqualTo("기존 제목");
        assertThat(requests.get()).isEqualTo(2);
    }

    @ParameterizedTest
    @ValueSource(strings = {"pfId", "templateId", "variables", "disableSms"})
    @DisplayName("추가 옵션으로 채널·템플릿·변수·대체발송 설정을 바꾸면 제출 전에 거절한다")
    void rejectsProtectedOptionOverrides(String key) {
        acceptingProvider();
        assertThatThrownBy(() -> client.send(message(CORRELATION_ID), config(), "제목", Map.of(key, "override")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(requests.get()).isZero();
    }

    @Test
    @DisplayName("별도 제목과 추가 옵션 제목이 충돌하거나 기본형에 제목을 끼워 넣으면 제출하지 않는다")
    void rejectsConflictingTitleOptions() {
        acceptingProvider();
        assertThatThrownBy(() -> client.send(message(CORRELATION_ID), config(), "승인 제목", Map.of("title", "다른 제목")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> client.send(message(CORRELATION_ID), config(), null, Map.of("title", "끼워 넣은 제목")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(requests.get()).isZero();
    }

    @Test
    @DisplayName("빈 승인 액션 배열은 기본형 wire에서 완전히 생략한다")
    void omitsEmptyActionArrays() {
        acceptingProvider();
        assertThat(gateway.submit(
                                dispatch(null, Map.of("buttons", List.of(), "quickReplies", List.of())), CORRELATION_ID)
                        .status())
                .isEqualTo(AdminAlimtalkStatus.SENT);
        assertThat(kakaoOptions(CORRELATION_ID).has("title")).isFalse();
        assertThat(kakaoOptions(CORRELATION_ID).has("buttons")).isFalse();
        assertThat(kakaoOptions(CORRELATION_ID).has("quickReplies")).isFalse();
    }

    @Test
    @DisplayName("전 건 거절 응답은 SDK 예외와 원래 거절 목록을 그대로 전달한다")
    void preservesSdkAllRejectedException() {
        server.createContext(SEND_PATH, exchange -> {
            requests.incrementAndGet();
            exchange.getRequestBody().readAllBytes();
            respond(exchange, 200, """
                    {"groupInfo":{"count":{"total":1},"countForCharge":{"ata":{"82":1}},"app":{"profit":{}}},
                    "failedMessageList":[{"to":"01012345678","type":"ATA","statusCode":"1055"}],"messageList":[]}
                    """);
        });
        assertThatThrownBy(() -> client.send(message(CORRELATION_ID), config(), "승인 제목"))
                .isInstanceOf(SolapiMessageNotReceivedException.class)
                .satisfies(error -> assertThat(((SolapiMessageNotReceivedException) error).getFailedMessageList())
                        .singleElement()
                        .satisfies(
                                failure -> assertThat(failure.getStatusCode()).isEqualTo("1055")));
        assertThat(requests.get()).isOne();
        assertThat(gateway.submit(dispatch("승인 제목", templateOptions()), CORRELATION_ID))
                .satisfies(result -> {
                    assertThat(result.status()).isEqualTo(AdminAlimtalkStatus.FAILED);
                    assertThat(result.providerCode()).isEqualTo("1055");
                });
        assertThat(requests.get()).isEqualTo(2);
    }

    @Test
    @DisplayName("빈 HTTP 성공 응답도 SDK의 빈 응답 예외를 유지한다")
    void preservesSdkEmptyResponseException() {
        server.createContext(SEND_PATH, exchange -> {
            requests.incrementAndGet();
            exchange.getRequestBody().readAllBytes();
            exchange.sendResponseHeaders(204, -1);
            exchange.close();
        });
        assertThatThrownBy(() -> client.send(message(CORRELATION_ID), config()))
                .isInstanceOf(SolapiEmptyResponseException.class);
        assertThat(requests.get()).isOne();
    }

    @ParameterizedTest
    @ValueSource(ints = {307, 308, 400, 401, 403, 408, 429, 500, 502, 503, 504})
    @DisplayName("제목·액션 본문도 리다이렉트·즉시 재시도 응답 뒤 유료 POST를 다시 보내지 않는다")
    void neverRepeatsPaidPostAfterHttpResponse(int responseCode) {
        server.createContext("/", exchange -> {
            requests.incrementAndGet();
            exchange.getRequestBody().readAllBytes();
            exchange.getResponseHeaders().add("Location", "/retried");
            exchange.getResponseHeaders().add("Retry-After", "0");
            exchange.sendResponseHeaders(responseCode, -1);
            exchange.close();
        });
        assertThat(gateway.submit(dispatch("승인 제목", templateOptions()), CORRELATION_ID)
                        .status())
                .isEqualTo(AdminAlimtalkStatus.UNKNOWN);
        assertThat(requests.get()).isEqualTo(1);
    }

    @Test
    @DisplayName("공급자가 제목·액션 본문을 받은 뒤 연결을 닫아도 다시 제출하지 않는다")
    void doesNotResubmitAfterAmbiguousDisconnect() {
        server.createContext("/", exchange -> {
            requests.incrementAndGet();
            exchange.getRequestBody().readAllBytes();
            exchange.close();
        });
        assertThat(gateway.submit(dispatch("승인 제목", templateOptions()), CORRELATION_ID)
                        .status())
                .isEqualTo(AdminAlimtalkStatus.UNKNOWN);
        assertThat(requests.get()).isEqualTo(1);
    }

    private void acceptingProvider() {
        server.createContext(SEND_PATH, exchange -> {
            requests.incrementAndGet();
            path.set(
                    exchange.getRequestMethod() + " " + exchange.getRequestURI().getPath());
            authorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
            JsonNode body = objectMapper.readTree(exchange.getRequestBody().readAllBytes());
            String correlationId = body.path("messages")
                    .path(0)
                    .path("customFields")
                    .path("alimtalkId")
                    .asString();
            received.put(correlationId, body);
            respond(exchange, 200, """
                    {"groupInfo":{"count":{"total":1},"countForCharge":{"ata":{"82":1}},"app":{"profit":{}}},
                    "failedMessageList":[],"messageList":[{"messageId":"m1","statusCode":"2000",
                    "customFields":{"alimtalkId":"%s"}}]}
                    """.formatted(correlationId));
        });
    }

    private void respond(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }

    private JsonNode kakaoOptions(String correlationId) {
        return received.get(correlationId).path("messages").path(0).path("kakaoOptions");
    }

    private Message message(String correlationId) {
        KakaoOption options = new KakaoOption();
        options.setPfId("pf-test");
        options.setTemplateId("overdue-template");
        options.setDisableSms(true);
        options.setVariables(Map.of("#{납부액}", "350,000"));
        Message message = new Message();
        message.setType(MessageType.ATA);
        message.setTo("01012345678");
        message.setCountry("82");
        message.setCustomFields(Map.of("alimtalkId", correlationId));
        message.setKakaoOptions(options);
        return message;
    }

    private SendRequestConfig config() {
        SendRequestConfig config = new SendRequestConfig(null, false, true, null);
        config.setAllowDuplicates(false);
        return config;
    }

    private Map<String, Object> templateOptions() {
        return Map.of(
                "buttons",
                List.of(Map.of(
                        "buttonType",
                        "AL",
                        "buttonName",
                        "납부 내역",
                        "linkAnd",
                        "landy://payments/42",
                        "linkIos",
                        "landy://payments/42",
                        "chatExtra",
                        "수납 안내",
                        "targetOut",
                        false)),
                "quickReplies",
                List.of(Map.of(
                        "linkType",
                        "WL",
                        "name",
                        "문의",
                        "linkMo",
                        "https://example.com/contact",
                        "linkPc",
                        "https://example.com/contact",
                        "targetOut",
                        true)));
    }

    private AdminAlimtalkDispatch dispatch() {
        return dispatch(null, Map.of());
    }

    private AdminAlimtalkDispatch dispatch(String title, Map<String, Object> options) {
        return new AdminAlimtalkDispatch(
                "01012345678", "pf-test", "overdue-template", Map.of("#{납부액}", "350,000"), title, options);
    }
}

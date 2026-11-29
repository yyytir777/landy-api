package com.landy.admin.infra.solapi;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

/** 승인 템플릿 조회의 SDK 역직렬화·인증과 실패 처리를 실제 로컬 서버로 검증한다. 외부 공급자는 호출하지 않는다. */
class AdminSolapiTemplateClientTest {

    private HttpServer server;
    private AdminSolapiTemplateClient client;

    @BeforeEach
    void setUp() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.start();
        client = new AdminSolapiTemplateClient(
                "test-key",
                "test-secret",
                "http://127.0.0.1:" + server.getAddress().getPort());
    }

    @AfterEach
    void tearDown() {
        server.stop(0);
    }

    @Test
    @DisplayName("공급자 변수 이름을 발송과 미리보기에서 쓰는 #{...} 키로 돌려준다")
    void findsRemoteTemplateWithNormalizedVariableKeys() {
        AtomicReference<String> authorization = new AtomicReference<>();
        server.createContext("/kakao/v2/templates/overdue-template", exchange -> {
            authorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
            // 조회 API는 bare name을 주지만, 이미 #{...} 형태로 오는 값도 그대로 받아야 한다.
            respond(exchange, 200, """
                    {"templateId":"overdue-template","name":"미납 안내",
                     "content":"#{세대정보}, #{청구항목} #{납부액}원이 미납 상태입니다.","status":"APPROVED",
                     "variables":[{"name":"세대정보"},{"name":"#{청구항목}"},{"name":"납부액"}]}
                    """);
        });

        assertThat(client.findRemoteTemplate("overdue-template")).get().satisfies(template -> {
            assertThat(template.templateId()).isEqualTo("overdue-template");
            assertThat(template.name()).isEqualTo("미납 안내");
            assertThat(template.status()).isEqualTo("APPROVED");
            assertThat(template.content()).isEqualTo("#{세대정보}, #{청구항목} #{납부액}원이 미납 상태입니다.");
            assertThat(template.variableNames()).containsExactly("#{세대정보}", "#{청구항목}", "#{납부액}");
            assertThat(template.emphasizeType()).isNull();
            assertThat(template.emphasizeTitle()).isNull();
            assertThat(template.emphasizeSubtitle()).isNull();
        });
        assertThat(authorization.get()).startsWith("HMAC-SHA256 ").contains("Apikey=test-key");
    }

    @Test
    @DisplayName("강조형 승인 제목과 보조 문구를 보존하고 제목 전용 변수도 필수 변수에 포함한다")
    void readsEmphasizedTemplateAndTitleOnlyVariables() {
        server.createContext("/kakao/v2/templates/emphasized-template", exchange -> respond(exchange, 200, """
                {"templateId":"emphasized-template","name":"미납 안내","status":"APPROVED","channelId":"pf-test","messageType":"BA",
                 "content":"#{납부액}원이 미납 상태입니다.","emphasizeType":"TEXT",
                 "emphasizeTitle":"#{세입자명}님 미납 안내","emphasizeSubtitle":"미납 알림",
                 "extra":"참고 문구","ad":"안내 문구","dateUpdated":"2026-10-18T12:00:00Z",
                 "buttons":[{"buttonType":"WL","buttonName":"계약 확인","linkMo":"https://fixture.invalid/#{계약번호}"}],
                 "quickReplies":[{"linkType":"WL","name":"문의","linkMo":"https://fixture.invalid/help"}],
                 "variables":[{"name":"납부액"}]}
                """));

        assertThat(client.findRemoteTemplate("emphasized-template")).get().satisfies(template -> {
            assertThat(template.emphasizeType()).isEqualTo("TEXT");
            assertThat(template.emphasizeTitle()).isEqualTo("#{세입자명}님 미납 안내");
            assertThat(template.emphasizeSubtitle()).isEqualTo("미납 알림");
            assertThat(template.pfId()).isEqualTo("pf-test");
            assertThat(template.messageType()).isEqualTo("BA");
            assertThat(template.extra()).isEqualTo("참고 문구");
            assertThat(template.ad()).isEqualTo("안내 문구");
            assertThat(template.providerUpdatedAt()).isEqualTo("2026-10-18T12:00:00Z");
            assertThat(template.variableNames()).containsExactly("#{납부액}", "#{세입자명}", "#{계약번호}");
            assertThat(template.buttons())
                    .singleElement()
                    .satisfies(button -> assertThat(button)
                            .containsEntry("buttonType", "WL")
                            .containsEntry("buttonName", "계약 확인")
                            .containsEntry("linkMo", "https://fixture.invalid/#{계약번호}"));
            assertThat(template.quickReplies())
                    .singleElement()
                    .satisfies(reply ->
                            assertThat(reply).containsEntry("linkType", "WL").containsEntry("name", "문의"));
        });
    }

    @DisplayName("기본형·강조형 승인 원본의 메시지 유형 직렬화 값을 그대로 보존한다")
    @ParameterizedTest
    @CsvSource({"BA,NONE", "EX,TEXT", "AD,NONE", "MI,TEXT"})
    void preservesSupportedProviderFormsAndMessageTypes(String messageType, String form) {
        server.createContext(
                "/kakao/v2/templates/approved",
                exchange -> respond(exchange, 200, """
                {"templateId":"approved","channelId":"pf-test","status":"APPROVED","messageType":"%s",
                 "emphasizeType":"%s","content":"변수 없는 승인 본문","emphasizeTitle":%s,"emphasizeSubtitle":%s}
                """.formatted(
                                messageType,
                                form,
                                "TEXT".equals(form) ? "\"강조 제목\"" : "null",
                                "TEXT".equals(form) ? "\"보조 문구\"" : "null")));
        assertThat(client.findRemoteTemplate("approved")).get().satisfies(template -> {
            assertThat(template.messageType()).isEqualTo(messageType);
            assertThat(template.emphasizeType()).isEqualTo(form);
            assertThat(template.variableNames()).isEmpty();
            assertThat(template.snapshot().supported()).isTrue();
        });
    }

    @ParameterizedTest
    @ValueSource(ints = {400, 401, 403, 404, 429, 500, 502, 503})
    @DisplayName("승인 원본 조회 HTTP 오류는 빈 결과로 반환하고 요청 한 번으로 끝낸다")
    void providerHttpErrorsDoNotProduceApprovedMetadata(int status) {
        AtomicInteger requests = new AtomicInteger();
        server.createContext("/kakao/v2/templates/rejected", exchange -> {
            requests.incrementAndGet();
            exchange.getResponseHeaders().add("Retry-After", "0");
            respond(exchange, status, "{\"errorCode\":\"Rejected\",\"errorMessage\":\"fixture\"}");
        });
        assertThat(client.findRemoteTemplate("rejected")).isEmpty();
        assertThat(requests.get()).isOne();
    }

    @Test
    @DisplayName("본문이 없는 성공 JSON은 가져올 수 있어도 승인 저장본으로 사용할 수 없다")
    void incompleteSuccessfulProviderBodyIsUnusable() {
        server.createContext("/kakao/v2/templates/incomplete", exchange -> respond(exchange, 200, """
                {"templateId":"incomplete","channelId":"pf-test","status":"APPROVED","messageType":"BA","emphasizeType":"NONE"}
                """));
        assertThat(client.findRemoteTemplate("incomplete")).get().satisfies(template -> {
            assertThat(template.content()).isEmpty();
            assertThat(template.snapshot().supported()).isFalse();
        });
    }

    @Test
    @DisplayName("연결이 응답 전에 끊기면 승인 원본을 만들지 않고 재접속하지 않는다")
    void disconnectedProviderDoesNotProduceMetadata() {
        AtomicInteger requests = new AtomicInteger();
        server.createContext("/kakao/v2/templates/disconnected", exchange -> {
            requests.incrementAndGet();
            exchange.close();
        });
        assertThat(client.findRemoteTemplate("disconnected")).isEmpty();
        assertThat(requests.get()).isOne();
    }

    @Test
    @DisplayName("승인 템플릿 조회가 실패하면 비어 있는 결과를 돌려준다")
    void remoteTemplateLookupFailureIsEmpty() {
        // SDK는 오류 응답을 선언되지 않은 checked 예외로 던진다. 실제로 던져지는 방식을 그대로 재현한다.
        server.createContext("/kakao/v2/templates/missing-template", exchange -> respond(exchange, 404, """
                        {"errorCode":"NotFound","errorMessage":"템플릿이 없습니다."}
                        """));

        assertThat(client.findRemoteTemplate("missing-template")).isEmpty();
    }

    private static void respond(HttpExchange exchange, int status, String body) throws IOException {
        byte[] response = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, response.length);
        exchange.getResponseBody().write(response);
        exchange.close();
    }
}

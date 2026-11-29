package com.landy.core.translation.infra.openrouter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import java.net.InetSocketAddress;
import java.net.URI;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import com.sun.net.httpserver.HttpServer;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;

class OpenRouterTranslationClientTest {
    private final ObjectMapper mapper = new ObjectMapper();
    private final AtomicReference<JsonNode> received = new AtomicReference<>();
    private final AtomicReference<byte[]> response = new AtomicReference<>();
    private HttpServer server;
    private OpenRouterTranslationClient client;

    @BeforeEach
    void setUp() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/v1/chat/completions", exchange -> {
            try (exchange) {
                received.set(mapper.readTree(exchange.getRequestBody().readAllBytes()));
                byte[] bytes = response.get();
                exchange.sendResponseHeaders(200, bytes.length);
                exchange.getResponseBody().write(bytes);
            }
        });
        server.start();
        URI base = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/api/v1");
        client = new OpenRouterTranslationClient(
                mapper, base, "local-fixture-key", "fixture/model", Duration.ofSeconds(2));
    }

    @AfterEach
    void tearDown() {
        if (server != null) server.stop(0);
    }

    private void respond(String finish, Map<String, ?> result) {
        String content = mapper.writeValueAsString(result);
        response.set(mapper.writeValueAsBytes(
                Map.of("choices", List.of(Map.of("finish_reason", finish, "message", Map.of("content", content))))));
    }

    @Test
    void reviewedTextIsPostedAsUserDataToTheConfiguredPrivateRouteOnly() {
        String reviewed = "내일은 어렵습니다.\n금요일은 어떠세요?";
        String translated = "明天不方便。\n星期五怎麼樣？";
        respond("stop", Map.of("languageTag", "zh-Hant", "replyText", translated));

        assertThat(client.translate("zh-Hant", reviewed)).isEqualTo(translated);
        JsonNode request = received.get();
        assertThat(request.path("model").stringValue()).isEqualTo("fixture/model");
        assertThat(request.path("messages").size()).isEqualTo(2);
        assertThat(request.at("/messages/1/role").stringValue()).isEqualTo("user");
        assertThat(request.at("/messages/1/content").stringValue()).isEqualTo(reviewed);
        assertThat(request.at("/provider/zdr").booleanValue()).isTrue();
        assertThat(request.at("/provider/data_collection").stringValue()).isEqualTo("deny");
        assertThat(request.at("/provider/allow_fallbacks").booleanValue()).isFalse();
    }

    @Test
    void aKeyAloneUsesTheDefaultStructuredModel() {
        URI base = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/api/v1");
        var withKeyOnly = new OpenRouterTranslationClient(mapper, base, "local-fixture-key", "", Duration.ofSeconds(2));
        respond("stop", Map.of("languageTag", "vi", "replyText", "Xin chào"));
        assertThat(withKeyOnly.translate("vi", "안녕하세요")).isEqualTo("Xin chào");
        assertThat(received.get().path("model").stringValue()).isEqualTo("openai/gpt-4.1-mini");
    }

    @Test
    void mismatchedScriptCannotBecomeASuccessfulReply() {
        respond("stop", Map.of("languageTag", "zh-Hans", "replyText", "明天可以。"));
        assertThatExceptionOfType(BusinessException.class)
                .isThrownBy(() -> client.translate("zh-Hant", "내일 됩니다."))
                .extracting(BusinessException::getErrorCode)
                .isEqualTo(ErrorCode.TRANSLATION_UNAVAILABLE);
    }

    @ParameterizedTest
    @ValueSource(strings = {"length", "content_filter"})
    void partialOrRefusedCompletionDoesNotExposePartialProviderOutput(String finish) {
        respond(finish, Map.of("languageTag", "vi", "replyText", "partial text"));
        assertThatExceptionOfType(BusinessException.class)
                .isThrownBy(() -> client.translate("vi", "안녕하세요"))
                .extracting(BusinessException::getErrorCode)
                .isEqualTo(ErrorCode.TRANSLATION_UNAVAILABLE);
    }

    @Test
    void replyDeadlineIncludesTheResponseBodyAfterHeadersHaveArrived() throws Exception {
        CountDownLatch headersSent = new CountDownLatch(1);
        CountDownLatch finishBody = new CountDownLatch(1);
        server.createContext("/slow/chat/completions", exchange -> {
            try (exchange) {
                exchange.sendResponseHeaders(200, 0);
                exchange.getResponseBody().write('{');
                exchange.getResponseBody().flush();
                headersSent.countDown();
                try {
                    finishBody.await(5, TimeUnit.SECONDS);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                }
            }
        });
        URI base = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/slow");
        var bounded =
                new OpenRouterTranslationClient(mapper, base, "fixture-key", "fixture/model", Duration.ofMillis(500));
        var request = CompletableFuture.supplyAsync(() -> bounded.translate("vi", "확인해 주세요."));
        try {
            assertThat(headersSent.await(2, TimeUnit.SECONDS)).isTrue();
            assertThatExceptionOfType(ExecutionException.class)
                    .isThrownBy(() -> request.get(2, TimeUnit.SECONDS))
                    .havingCause()
                    .isInstanceOf(BusinessException.class)
                    .extracting(cause -> ((BusinessException) cause).getErrorCode())
                    .isEqualTo(ErrorCode.TRANSLATION_UNAVAILABLE);
        } finally {
            finishBody.countDown();
        }
    }

    private Map<String, Object> completeAnalysis() {
        return Map.of(
                "status",
                "ok",
                "languageTags",
                List.of("vi"),
                "translationKo",
                "내일 오후 3시에는 집에 없습니다. 오후 5시 이후에 오실 수 있나요?",
                "explanationKo",
                "오후 5시 이후 방문을 요청해요.",
                "draftKo",
                "일정을 확인해 볼게요.");
    }

    @Test
    void oneProviderCompletionSuppliesDirectTranslationSummaryAndDraft() {
        Map<String, Object> fields = completeAnalysis();
        respond("stop", fields);
        var result = client.analyze(
                "Ngày mai lúc 3 giờ chiều tôi không có nhà. Anh/chị có thể đến sau 5 giờ chiều không ạ?");
        assertThat(result.languageTags()).containsExactly("vi");
        assertThat(result.translationKo()).isEqualTo(fields.get("translationKo"));
        assertThat(result.explanationKo()).isEqualTo(fields.get("explanationKo"));
        assertThat(result.draftKo()).isEqualTo(fields.get("draftKo"));
    }

    @ParameterizedTest
    @CsvSource({"translationKo,true", "translationKo,false", "explanationKo,true", "explanationKo,false"})
    void incompleteAnalysisCannotIssueASuccessfulPartialResult(String field, boolean omitted) {
        Map<String, Object> fields = new HashMap<>(completeAnalysis());
        if (omitted) fields.remove(field);
        else fields.put(field, " \u00A0 ");
        respond("stop", fields);
        assertThatExceptionOfType(BusinessException.class)
                .isThrownBy(() -> client.analyze("xin chào"))
                .extracting(BusinessException::getErrorCode)
                .isEqualTo(ErrorCode.TRANSLATION_UNAVAILABLE);
    }

    @Test
    void analysisReportsEveryWrittenLanguageSoTheServerCanApplyReplyPriority() {
        Map<String, Object> fields = new HashMap<>(completeAnalysis());
        fields.put("languageTags", List.of("ko", "vi"));
        respond("stop", fields);

        var result = client.analyze("내일 방문 가능해요? Anh/chị có thể đến không ạ?");

        assertThat(result.languageTags()).containsExactly("ko", "vi");
        JsonNode schema = received.get().at("/response_format/json_schema/schema");
        assertThat(schema.at("/properties/languageTags/type").stringValue()).isEqualTo("array");
        assertThat(schema.at("/properties/languageTags/items/type").stringValue())
                .isEqualTo("string");
        assertThat(schema.path("required").toString()).contains("\"languageTags\"");
    }

    @ParameterizedTest
    @ValueSource(strings = {"[]", "\"vi\"", "[1]", "[\"vi\", null]", "[\" \"]"})
    void malformedLanguageListCannotBecomeASuccessfulAnalysis(String languageTags) {
        Map<String, Object> fields = new HashMap<>(completeAnalysis());
        fields.put("languageTags", mapper.readTree(languageTags));
        respond("stop", fields);

        assertThatExceptionOfType(BusinessException.class)
                .isThrownBy(() -> client.analyze("xin chào"))
                .extracting(BusinessException::getErrorCode)
                .isEqualTo(ErrorCode.TRANSLATION_UNAVAILABLE);
    }

    @Test
    void ambiguousLanguageCanBeReportedWithoutFabricatingKoreanFields() {
        respond(
                "stop",
                Map.of(
                        "status",
                        "undetermined",
                        "languageTags",
                        List.of(),
                        "translationKo",
                        "",
                        "explanationKo",
                        "",
                        "draftKo",
                        ""));
        assertThatExceptionOfType(BusinessException.class)
                .isThrownBy(() -> client.analyze("OK"))
                .extracting(BusinessException::getErrorCode)
                .isEqualTo(ErrorCode.TRANSLATION_LANGUAGE_UNDETERMINED);
    }
}

package com.landy.admin.contractocr.presentation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.stream.Stream;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import com.landy.admin.AdminApplication;
import com.landy.admin.fixture.AdminFirebaseTestConfiguration;
import com.landy.contractocr.application.ContractOcrCallbackRouter;
import com.landy.contractocr.application.dto.ContractOcrAnalysisCompletionCommand;
import com.landy.contractocr.application.dto.ContractOcrClaimCommand;
import com.landy.contractocr.application.dto.ContractOcrFailureCommand;

/**
 * worker callback handler는 실제 서블릿 컨테이너에서 경로 표기와 관계없이 HMAC 검증 없이는 실행되지 않는다.
 *
 * <p>MVC는 경로 세그먼트를 디코딩하고 {@code ;} 파라미터를 지운 값으로 handler를 찾고, 공통 사용자 인증도 같은 값으로
 * callback 경로를 제외한다. 서명 필터가 원시 URI 접두사만 보면 {@code %2D}·{@code ;} 표기가 필터와 사용자 인증을 모두
 * 건너뛰고 controller에 닿으므로, Tomcat의 URI 처리까지 포함해 실제 포트로 확인한다. 서명 대상 경로는 worker 서명자와 같은
 * 원시 URI다.
 */
@SpringBootTest(classes = AdminApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(AdminFirebaseTestConfiguration.class)
class ContractOcrCallbackPathCoverageTest {

    private static final String ATTEMPT_ID = "00000000-0000-0000-0000-000000000001";
    private static final String CLAIM_BODY = "{\"schemaVersion\":1,\"invocationId\":\"invoke-1\"}";
    private static final String FAILURE_BODY =
            "{\"schemaVersion\":1,\"invocationId\":\"invoke-1\",\"errorType\":\"WORKER_TIMEOUT\",\"retryable\":true}";
    private static final String CLAIM_PATH = "/internal/v1/contract-ocr/tasks/" + ATTEMPT_ID + "/claim";
    private static final String FAILURE_PATH = "/internal/v1/contract-ocr/attempts/" + ATTEMPT_ID + "/failure";
    private static final String COMPLETION_PATH =
            "/internal/v1/contract-ocr/attempts/" + ATTEMPT_ID + "/analysis-completion";
    private static final String ARTIFACT_BODY = """
            {"key":"attempt/artifact.json","versionId":"version-1","checksumSha256":"%s"}
            """.formatted("A".repeat(43) + "=");
    private static final String COMPLETION_BODY = """
            {"schemaVersion":1,"invocationId":"invoke-1","transcript":%s,
             "normalizedPages":[{"sourceId":"00000000-0000-0000-0000-000000000002","pageIndex":0,"artifact":%s}],
             "draft":%s,"inputFingerprint":"fingerprint","model":"test-model","promptVersion":"1","draftSchemaVersion":"1"}
            """.formatted(ARTIFACT_BODY, ARTIFACT_BODY, ARTIFACT_BODY);

    private final JsonMapper json = JsonMapper.builder().build();

    @LocalServerPort
    private int port;

    @Value("${contract-ocr.callback.secret}")
    private String secret;

    @MockitoBean
    private ContractOcrCallbackRouter callbackRouter;

    @ParameterizedTest
    @ValueSource(
            strings = {
                "/internal/v1/contract-ocr/tasks/" + ATTEMPT_ID + "/claim",
                "/internal/v1/contract%2Docr/tasks/" + ATTEMPT_ID + "/claim",
                "/internal/v1/contract%2docr/tasks/" + ATTEMPT_ID + "/claim",
                "/internal/v1/contract-ocr;x/tasks/" + ATTEMPT_ID + "/claim",
                "/internal/v1;x/contract-ocr/tasks/" + ATTEMPT_ID + "/claim",
                "/%69nternal/v1/contract-ocr/tasks/" + ATTEMPT_ID + "/claim"
            })
    void unsignedClaimNeverReachesTheHandler(String path) throws Exception {
        HttpResponse<String> response = post(path, CLAIM_BODY);

        assertUnauthorizedProblem(response);
        verifyNoInteractions(callbackRouter);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "/internal/v1/contract-ocr/attempts/" + ATTEMPT_ID + "/failure",
                "/internal/v1/contract%2Docr/attempts/" + ATTEMPT_ID + "/failure",
                "/internal/v1/contract-ocr;x/attempts/" + ATTEMPT_ID + "/failure",
                "/internal/v1/contract-ocr/attempts;x/" + ATTEMPT_ID + "/failure"
            })
    void unsignedResultCallbackNeverReachesTheHandler(String path) throws Exception {
        HttpResponse<String> response = post(path, FAILURE_BODY);

        assertUnauthorizedProblem(response);
        verifyNoInteractions(callbackRouter);
    }

    /** MVC가 handler를 찾지 못하는 표기(원시 {@code ..} 세그먼트)는 서명과 관계없이 handler에 닿지 않는다. */
    @Test
    void unmappedSpellingIsNotFoundWithoutReachingTheHandler() throws Exception {
        HttpResponse<String> response =
                post("/internal%2Dx/../v1/contract-ocr/tasks/" + ATTEMPT_ID + "/claim", CLAIM_BODY);

        assertThat(response.statusCode()).isEqualTo(404);
        verifyNoInteractions(callbackRouter);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "/internal/v1/contract-ocr/tasks/" + ATTEMPT_ID + "/claim",
                "/internal/v1/contract%2Docr/tasks/" + ATTEMPT_ID + "/claim"
            })
    void requestSignedOverTheRawUriReachesTheHandler(String path) throws Exception {
        HttpResponse<String> response = post(path, CLAIM_BODY, signatureHeaders(path, CLAIM_BODY));

        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        verify(callbackRouter).claim(eq(ATTEMPT_ID), any(ContractOcrClaimCommand.class));
    }

    @ParameterizedTest
    @MethodSource("requiredCallbackFields")
    void signedCallbackRejectsMissingAndNullPrimitivesBeforeStateTransitions(
            String path, String validBody, String field) throws Exception {
        ObjectNode body = (ObjectNode) json.readTree(validBody);
        ObjectNode owner = field.equals("pageIndex")
                ? (ObjectNode) body.path("normalizedPages").get(0)
                : body;
        owner.remove(field);
        String missingBody = json.writeValueAsString(body);
        HttpResponse<String> missing = post(path, missingBody, signatureHeaders(path, missingBody));
        assertThat(missing.statusCode()).as(missing.body()).isEqualTo(400);

        owner.putNull(field);
        String nullBody = json.writeValueAsString(body);
        HttpResponse<String> explicitNull = post(path, nullBody, signatureHeaders(path, nullBody));
        assertThat(explicitNull.statusCode()).as(explicitNull.body()).isEqualTo(400);
        verifyNoInteractions(callbackRouter);
    }

    @Test
    void signedCompletionKeepsAnExplicitZeroPageIndex() throws Exception {
        HttpResponse<String> response =
                post(COMPLETION_PATH, COMPLETION_BODY, signatureHeaders(COMPLETION_PATH, COMPLETION_BODY));

        assertThat(response.statusCode()).as(response.body()).isEqualTo(202);
        ArgumentCaptor<ContractOcrAnalysisCompletionCommand> command =
                ArgumentCaptor.forClass(ContractOcrAnalysisCompletionCommand.class);
        verify(callbackRouter).completeAnalysis(eq(ATTEMPT_ID), command.capture());
        assertThat(command.getValue().normalizedPages().getFirst().pageIndex()).isZero();
    }

    @Test
    void signedFailureKeepsAnExplicitFalseRetryableFlag() throws Exception {
        String body = FAILURE_BODY.replace("\"retryable\":true", "\"retryable\":false");
        HttpResponse<String> response = post(FAILURE_PATH, body, signatureHeaders(FAILURE_PATH, body));

        assertThat(response.statusCode()).as(response.body()).isEqualTo(202);
        ArgumentCaptor<ContractOcrFailureCommand> command = ArgumentCaptor.forClass(ContractOcrFailureCommand.class);
        verify(callbackRouter).fail(eq(ATTEMPT_ID), command.capture());
        assertThat(command.getValue().retryable()).isFalse();
    }

    private static Stream<Arguments> requiredCallbackFields() {
        return Stream.of(
                Arguments.of(CLAIM_PATH, CLAIM_BODY, "schemaVersion"),
                Arguments.of(COMPLETION_PATH, COMPLETION_BODY, "schemaVersion"),
                Arguments.of(COMPLETION_PATH, COMPLETION_BODY, "pageIndex"),
                Arguments.of(FAILURE_PATH, FAILURE_BODY, "schemaVersion"),
                Arguments.of(FAILURE_PATH, FAILURE_BODY, "retryable"));
    }

    private void assertUnauthorizedProblem(HttpResponse<String> response) {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(401);
        assertThat(response.headers().firstValue("Content-Type"))
                .hasValueSatisfying(
                        contentType -> assertThat(contentType).startsWith(MediaType.APPLICATION_PROBLEM_JSON_VALUE));
        var problem = json.readTree(response.body());
        assertThat(problem.get("type").asString()).isEqualTo("/problems/contract-ocr-callback-unauthorized");
        assertThat(problem.get("title").asString()).isEqualTo("Unauthorized");
        assertThat(problem.get("status").intValue()).isEqualTo(401);
        assertThat(problem.get("detail").asString()).isEqualTo("계약서 분석 callback 인증에 실패했습니다.");
        assertThat(problem.has("instance")).isFalse();
    }

    private HttpResponse<String> post(String path, String body, String... headers) throws Exception {
        try (HttpClient client = HttpClient.newHttpClient()) {
            HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                    .timeout(Duration.ofSeconds(10))
                    .header("Content-Type", MediaType.APPLICATION_JSON_VALUE)
                    .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8));
            if (headers.length > 0) {
                request.headers(headers);
            }
            return client.send(request.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        }
    }

    /** worker 서명자와 같이 원시 URI(쿼리 제외)로 canonical 문자열을 만든다. */
    private String[] signatureHeaders(String rawPath, String body) throws Exception {
        String timestamp = Long.toString(Instant.now().toEpochMilli());
        String bodyHash = HexFormat.of()
                .formatHex(MessageDigest.getInstance("SHA-256").digest(body.getBytes(StandardCharsets.UTF_8)));
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        byte[] signature = mac.doFinal(
                String.join("\n", timestamp, "POST", rawPath, bodyHash).getBytes(StandardCharsets.UTF_8));
        return new String[] {
            "X-Landy-Timestamp", timestamp, "X-Landy-Signature", HexFormat.of().formatHex(signature)
        };
    }
}

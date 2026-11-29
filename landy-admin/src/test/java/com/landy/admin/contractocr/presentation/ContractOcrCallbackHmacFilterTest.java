package com.landy.admin.contractocr.presentation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HexFormat;
import java.util.concurrent.atomic.AtomicInteger;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import jakarta.servlet.FilterChain;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import tools.jackson.databind.json.JsonMapper;

import com.landy.contractocr.implementation.ContractOcrCallbackProperties;

class ContractOcrCallbackHmacFilterTest {

    private static final String SECRET = "callback-test-secret";
    private static final String CALLBACK_PATH =
            "/internal/v1/contract-ocr/attempts/00000000-0000-0000-0000-000000000001/analysis-completion";
    private static final Instant NOW = Instant.parse("2026-09-29T00:00:00Z");
    private static final int MAX_BODY_BYTES = 256;
    private static final byte[] BODY = "{\"result\":\"완료\"}".getBytes(StandardCharsets.UTF_8);

    private final JsonMapper json = JsonMapper.builder().build();
    private final ContractOcrCallbackHmacFilter filter = new ContractOcrCallbackHmacFilter(
            new ContractOcrCallbackProperties(SECRET, Duration.ofMinutes(5), MAX_BODY_BYTES),
            json,
            Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    void oversizedBodyReturnsExistingBadRequestProblemBeforeAuthentication() throws Exception {
        var request = request(new byte[MAX_BODY_BYTES + 1]);
        var response = new MockHttpServletResponse();
        var chain = mock(FilterChain.class);

        filter.doFilter(request, response, chain);

        assertProblem(response, 400, "/problems/invalid-request", "Bad Request", "요청이 올바르지 않습니다.");
        verifyNoInteractions(chain);
    }

    @Test
    void missingAuthenticationReturnsExistingUnauthorizedProblem() throws Exception {
        var response = new MockHttpServletResponse();
        var chain = mock(FilterChain.class);

        filter.doFilter(request(BODY), response, chain);

        assertUnauthorizedProblem(response);
        verifyNoInteractions(chain);
    }

    @Test
    void signedRequestWithTamperedBodyReturnsExistingUnauthorizedProblem() throws Exception {
        var request = signedRequest(BODY, NOW);
        request.setContent("{\"result\":\"변조\"}".getBytes(StandardCharsets.UTF_8));
        var response = new MockHttpServletResponse();
        var chain = mock(FilterChain.class);

        filter.doFilter(request, response, chain);

        assertUnauthorizedProblem(response);
        verifyNoInteractions(chain);
    }

    @Test
    void expiredButCorrectSignatureReturnsExistingUnauthorizedProblem() throws Exception {
        var request = signedRequest(BODY, NOW.minusSeconds(301));
        var response = new MockHttpServletResponse();
        var chain = mock(FilterChain.class);

        filter.doFilter(request, response, chain);

        assertUnauthorizedProblem(response);
        verifyNoInteractions(chain);
    }

    @Test
    void validSignaturePassesTheSameUtf8BodyToTheChainWithoutWritingAnErrorResponse() throws Exception {
        var request = signedRequest(BODY, NOW);
        var response = new MockHttpServletResponse();
        var calls = new AtomicInteger();

        filter.doFilter(request, response, (forwardedRequest, forwardedResponse) -> {
            calls.incrementAndGet();
            var forwarded = (HttpServletRequest) forwardedRequest;
            assertThat(forwarded.getMethod()).isEqualTo("POST");
            assertThat(forwarded.getRequestURI()).isEqualTo(CALLBACK_PATH);
            assertThat(forwarded.getInputStream().readAllBytes()).isEqualTo(BODY);
            assertThat(forwarded.getReader().readLine()).isEqualTo(new String(BODY, StandardCharsets.UTF_8));
            assertThat(ContractOcrCallbackHmacFilter.isVerified(forwarded)).isTrue();
            ((HttpServletResponse) forwardedResponse).setStatus(202);
        });

        assertThat(calls.get()).isEqualTo(1);
        assertThat(response.getStatus()).isEqualTo(202);
        assertThat(response.getContentType()).isNull();
        assertThat(response.getContentAsByteArray()).isEmpty();
    }

    /** MVC가 같은 handler로 해석하는 디코딩·{@code ;} 파라미터 표기도 서명 검증 범위에 든다. */
    @ParameterizedTest
    @ValueSource(
            strings = {
                "/internal/v1/contract%2Docr/attempts/00000000-0000-0000-0000-000000000001/failure",
                "/internal/v1/contract-ocr;x/attempts/00000000-0000-0000-0000-000000000001/failure",
                "/internal/v1;x/contract-ocr/attempts/00000000-0000-0000-0000-000000000001/failure",
                "/%69nternal/v1/contract-ocr/tasks/00000000-0000-0000-0000-000000000001/claim"
            })
    void appliesToEncodedAndParameterizedSpellingsOfTheCallbackPath(String path) throws Exception {
        var request = request(BODY);
        request.setRequestURI(path);
        var response = new MockHttpServletResponse();
        var chain = mock(FilterChain.class);

        filter.doFilter(request, response, chain);

        assertUnauthorizedProblem(response);
        verifyNoInteractions(chain);
    }

    @ParameterizedTest
    @ValueSource(strings = {"/internal/v1/contract-ocr", "/internal/v1/contract-ocrx/tasks/1/claim", "/v1/tenants"})
    void skipsPathsOutsideTheCallbackPrefix(String path) throws Exception {
        var request = request(BODY);
        request.setRequestURI(path);
        var response = new MockHttpServletResponse();
        var calls = new AtomicInteger();

        filter.doFilter(request, response, (forwardedRequest, forwardedResponse) -> {
            calls.incrementAndGet();
            assertThat(ContractOcrCallbackHmacFilter.isVerified((HttpServletRequest) forwardedRequest))
                    .isFalse();
        });

        assertThat(calls.get()).isEqualTo(1);
        assertThat(response.getContentAsByteArray()).isEmpty();
    }

    @Test
    void signatureCoversTheRawRequestUriOfAnEncodedSpelling() throws Exception {
        String encodedPath = "/internal/v1/contract%2Docr/attempts/00000000-0000-0000-0000-000000000001/failure";
        var request = signedRequest(BODY, NOW, encodedPath);
        var response = new MockHttpServletResponse();
        var calls = new AtomicInteger();

        filter.doFilter(request, response, (forwardedRequest, forwardedResponse) -> calls.incrementAndGet());

        assertThat(calls.get()).isEqualTo(1);
        assertThat(response.getContentAsByteArray()).isEmpty();
    }

    private MockHttpServletRequest request(byte[] body) {
        var request = new MockHttpServletRequest("POST", CALLBACK_PATH);
        request.setContentType(MediaType.APPLICATION_JSON_VALUE);
        request.setContent(body);
        return request;
    }

    private MockHttpServletRequest signedRequest(byte[] body, Instant timestamp) throws Exception {
        return signedRequest(body, timestamp, CALLBACK_PATH);
    }

    private MockHttpServletRequest signedRequest(byte[] body, Instant timestamp, String rawPath) throws Exception {
        var request = request(body);
        request.setRequestURI(rawPath);
        String timestampHeader = Long.toString(timestamp.toEpochMilli());
        String bodyHash =
                HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(body));
        String canonical = String.join("\n", timestampHeader, "POST", rawPath, bodyHash);
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        request.addHeader("X-Landy-Timestamp", timestampHeader);
        request.addHeader(
                "X-Landy-Signature", HexFormat.of().formatHex(mac.doFinal(canonical.getBytes(StandardCharsets.UTF_8))));
        return request;
    }

    private void assertUnauthorizedProblem(MockHttpServletResponse response) {
        assertProblem(
                response,
                401,
                "/problems/contract-ocr-callback-unauthorized",
                "Unauthorized",
                "계약서 분석 callback 인증에 실패했습니다.");
    }

    private void assertProblem(MockHttpServletResponse response, int status, String type, String title, String detail) {
        assertThat(response.getStatus()).isEqualTo(status);
        assertThat(response.getContentType()).isEqualTo(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        var problem = json.readTree(response.getContentAsByteArray());
        assertThat(problem.get("status").intValue()).isEqualTo(status);
        assertThat(problem.get("type").asString()).isEqualTo(type);
        assertThat(problem.get("title").asString()).isEqualTo(title);
        assertThat(problem.get("detail").asString()).isEqualTo(detail);
    }
}

package com.landy.admin.contractocr.presentation;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Locale;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.server.PathContainer;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.ServletRequestPathUtils;

import lombok.RequiredArgsConstructor;
import tools.jackson.databind.ObjectMapper;

import com.landy.admin.global.exception.AdminErrorCode;
import com.landy.admin.global.exception.AdminErrorCodeHttpMapper;
import com.landy.contractocr.global.config.ContractOcrClockConfig;
import com.landy.contractocr.implementation.ContractOcrCallbackProperties;

/**
 * 내부 callback 요청의 timestamp와 HMAC signature를 검증하는 servlet filter다.
 *
 * <p>적용 범위는 MVC가 handler를 찾을 때와 같은 파싱 경로(세그먼트 디코딩, {@code ;} 파라미터 제거)로 정한다. 서명 대상
 * canonical 문자열은 worker 서명자와 맞추려고 원시 URI를 그대로 쓴다. 검증을 통과한 요청에는 표시를 남기고,
 * {@link ContractOcrCallbackGuardInterceptor}가 callback handler 실행 직전에 그 표시를 다시 확인한다.
 */
@Component("adminContractOcrCallbackHmacFilter")
@RequiredArgsConstructor
public class ContractOcrCallbackHmacFilter extends OncePerRequestFilter {

    /** 서명 검증을 통과한 요청의 표시. 요청 속성은 서버만 쓸 수 있으므로 클라이언트가 위조할 수 없다. */
    static final String VERIFIED_ATTRIBUTE = ContractOcrCallbackHmacFilter.class.getName() + ".VERIFIED";

    private static final String CALLBACK_PATH_PREFIX = "/internal/v1/contract-ocr/";
    private static final String TIMESTAMP_HEADER = "X-Landy-Timestamp";
    private static final String SIGNATURE_HEADER = "X-Landy-Signature";
    private static final String HMAC_SHA_256 = "HmacSHA256";
    private static final String SHA_256 = "SHA-256";

    private final ContractOcrCallbackProperties properties;
    private final ObjectMapper objectMapper;

    @Qualifier(ContractOcrClockConfig.CONTRACT_OCR_CLOCK) private final Clock clock;

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !decodedPathWithinApplication(request).startsWith(CALLBACK_PATH_PREFIX);
    }

    /** 검증 표시가 있는 요청인지 확인한다. 표시는 서명을 통과한 요청에만 이 필터가 남긴다. */
    static boolean isVerified(HttpServletRequest request) {
        return Boolean.TRUE.equals(request.getAttribute(VERIFIED_ATTRIBUTE));
    }

    /** 필터와 guard가 같은 인증 실패 problem을 같은 바이트로 쓴다. */
    static void writeUnauthorized(HttpServletResponse response, ObjectMapper objectMapper) throws IOException {
        AdminErrorCode errorCode = AdminErrorCode.CONTRACT_OCR_CALLBACK_UNAUTHORIZED;
        writeProblem(
                response, AdminErrorCodeHttpMapper.toProblemDetail(errorCode, errorCode.getMessage()), objectMapper);
    }

    /**
     * MVC handler 매핑과 공통 사용자 인증 제외가 비교하는 값으로 경로를 만든다. 원시 URI로 판정하면
     * {@code contract%2Docr}, {@code contract-ocr;x} 같은 표기가 같은 handler에 닿으면서 서명 검증을 건너뛴다.
     */
    private static String decodedPathWithinApplication(HttpServletRequest request) {
        StringBuilder path = new StringBuilder();
        for (PathContainer.Element element :
                ServletRequestPathUtils.parse(request).pathWithinApplication().elements()) {
            path.append(
                    element instanceof PathContainer.PathSegment segment ? segment.valueToMatch() : element.value());
        }
        return path.toString();
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {
        ServletInputStream requestBody = request.getInputStream();
        byte[] body = requestBody.readNBytes(properties.getMaxBodyBytes() + 1);
        if (body.length > properties.getMaxBodyBytes()) {
            AdminErrorCode errorCode = AdminErrorCode.INVALID_REQUEST;
            writeProblem(
                    response,
                    AdminErrorCodeHttpMapper.toProblemDetail(errorCode, errorCode.getMessage()),
                    objectMapper);
            return;
        }
        if (!isAuthenticated(request, body)) {
            writeUnauthorized(response, objectMapper);
            return;
        }
        CachedBodyRequest cachedRequest = new CachedBodyRequest(request, body);
        cachedRequest.setAttribute(VERIFIED_ATTRIBUTE, Boolean.TRUE);
        filterChain.doFilter(cachedRequest, response);
    }

    private boolean isAuthenticated(HttpServletRequest request, byte[] body) {
        String timestamp = request.getHeader(TIMESTAMP_HEADER);
        String signature = request.getHeader(SIGNATURE_HEADER);
        if (timestamp == null || !timestamp.matches("^[0-9]{13}$") || signature == null) {
            return false;
        }

        long epochMillis;
        byte[] receivedSignature;
        try {
            epochMillis = Long.parseLong(timestamp);
            receivedSignature = HexFormat.of().parseHex(signature);
        } catch (IllegalArgumentException exception) {
            return false;
        }
        if (receivedSignature.length != 32 || isOutsideAllowedClockSkew(epochMillis)) {
            return false;
        }

        String canonicalRequest = canonicalString(request, timestamp, body);
        byte[] expectedSignature = sign(canonicalRequest);
        return MessageDigest.isEqual(expectedSignature, receivedSignature);
    }

    private boolean isOutsideAllowedClockSkew(long epochMillis) {
        Duration skew = Duration.between(Instant.ofEpochMilli(epochMillis), clock.instant())
                .abs();
        return skew.compareTo(properties.getAllowedClockSkew()) > 0;
    }

    private String canonicalString(HttpServletRequest request, String timestamp, byte[] body) {
        byte[] bodyDigest = digest(body);
        String bodyHash = HexFormat.of().formatHex(bodyDigest);
        return String.join(
                "\n", timestamp, request.getMethod().toUpperCase(Locale.ROOT), request.getRequestURI(), bodyHash);
    }

    private byte[] digest(byte[] body) {
        try {
            MessageDigest messageDigest = MessageDigest.getInstance(SHA_256);
            return messageDigest.digest(body);
        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException("SHA-256을 사용할 수 없습니다.", exception);
        }
    }

    private byte[] sign(String canonicalString) {
        try {
            Mac mac = Mac.getInstance(HMAC_SHA_256);
            mac.init(new SecretKeySpec(
                    properties.getSecret().getBytes(java.nio.charset.StandardCharsets.UTF_8), HMAC_SHA_256));
            return mac.doFinal(canonicalString.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException("callback HMAC을 생성할 수 없습니다.", exception);
        }
    }

    /** controller에 닿기 전에 거절하므로 advice 대신 같은 ProblemDetail을 직접 쓴다. */
    private static void writeProblem(HttpServletResponse response, ProblemDetail problem, ObjectMapper objectMapper)
            throws IOException {
        response.setStatus(problem.getStatus());
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        objectMapper.writeValue(response.getOutputStream(), problem);
    }

    private static final class CachedBodyRequest extends HttpServletRequestWrapper {

        private final byte[] body;

        private CachedBodyRequest(HttpServletRequest request, byte[] body) {
            super(request);
            this.body = body.clone();
        }

        @Override
        public ServletInputStream getInputStream() {
            ByteArrayInputStream inputStream = new ByteArrayInputStream(body);
            return new ServletInputStream() {
                @Override
                public boolean isFinished() {
                    return inputStream.available() == 0;
                }

                @Override
                public boolean isReady() {
                    return true;
                }

                @Override
                public void setReadListener(ReadListener readListener) {
                    throw new UnsupportedOperationException();
                }

                @Override
                public int read() {
                    return inputStream.read();
                }
            };
        }

        @Override
        public BufferedReader getReader() {
            return new BufferedReader(new InputStreamReader(getInputStream(), java.nio.charset.StandardCharsets.UTF_8));
        }
    }
}

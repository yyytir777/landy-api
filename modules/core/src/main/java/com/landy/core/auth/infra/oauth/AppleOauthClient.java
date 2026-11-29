package com.landy.core.auth.infra.oauth;

import java.security.interfaces.RSAPublicKey;
import java.time.Clock;
import java.util.Base64;
import java.util.Date;
import java.util.Locale;

import org.springframework.util.StringUtils;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jws;
import io.jsonwebtoken.Jwts;

import com.landy.core.auth.application.dto.OAuthUserInfo;
import com.landy.core.auth.infra.apple.AppleJwkCache;
import com.landy.core.auth.infra.apple.AppleProperties;
import com.landy.core.user.domain.type.OAuthProvider;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;

public class AppleOauthClient implements OAuthClient {

    private static final String APPLE_ISSUER = "https://appleid.apple.com";
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    private final AppleJwkCache jwkCache;
    private final AppleProperties properties;
    private final Clock clock;

    public AppleOauthClient(AppleJwkCache jwkCache, AppleProperties properties, Clock clock) {
        this.jwkCache = jwkCache;
        this.properties = properties;
        this.clock = clock;
    }

    @Override
    public boolean supports(OAuthProvider provider) {
        return provider == OAuthProvider.APPLE;
    }

    @Override
    public OAuthUserInfo fetchUserInfo(String token) {
        if (!StringUtils.hasText(token)) {
            throw authenticationFailed();
        }
        try {
            TokenHeader header = readHeader(token);
            if (!"RS256".equals(header.algorithm())) {
                throw authenticationFailed();
            }
            RSAPublicKey publicKey = jwkCache.get(header.keyId());
            Jws<Claims> parsed = Jwts.parser()
                    .verifyWith(publicKey)
                    .clock(() -> Date.from(clock.instant()))
                    .requireIssuer(APPLE_ISSUER)
                    .requireAudience(properties.clientId())
                    .build()
                    .parseSignedClaims(token);
            Claims claims = parsed.getPayload();
            String subject = claims.getSubject();
            String email = claims.get("email", String.class);
            if (!StringUtils.hasText(subject)
                    || !StringUtils.hasText(email)
                    || !isEmailVerified(claims.get("email_verified"))) {
                throw authenticationFailed();
            }
            String normalizedEmail = email.trim().toLowerCase(Locale.ROOT);
            return OAuthUserInfo.of(normalizedEmail, null, subject);
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            throw authenticationFailed();
        }
    }

    private TokenHeader readHeader(String token) throws Exception {
        String[] parts = token.split("\\.");
        if (parts.length != 3) {
            throw authenticationFailed();
        }
        byte[] decodedHeader = Base64.getUrlDecoder().decode(parts[0]);
        JsonNode header = OBJECT_MAPPER.readTree(decodedHeader);
        String keyId = header.path("kid").asText(null);
        String algorithm = header.path("alg").asText(null);
        return new TokenHeader(keyId, algorithm);
    }

    private boolean isEmailVerified(Object value) {
        return Boolean.TRUE.equals(value) || "true".equalsIgnoreCase(String.valueOf(value));
    }

    private BusinessException authenticationFailed() {
        return BusinessException.of(ErrorCode.OAUTH_AUTHENTICATION_FAILED);
    }

    private record TokenHeader(String keyId, String algorithm) {}
}

package com.landy.core.auth.infra.oauth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPublicKey;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.Date;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.web.client.ResourceAccessException;

import io.jsonwebtoken.Jwts;

import com.landy.core.auth.application.dto.OAuthUserInfo;
import com.landy.core.auth.infra.apple.AppleApi;
import com.landy.core.auth.infra.apple.AppleJwkCache;
import com.landy.core.auth.infra.apple.AppleProperties;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;

@ExtendWith(MockitoExtension.class)
class AppleOauthClientTest {

    private static final Instant NOW = Instant.parse("2026-08-26T00:00:00Z");
    private static final String CLIENT_ID = "com.landy.app";
    private static final String KEY_ID = "apple-key";

    @Mock
    private AppleApi appleApi;

    private KeyPair keyPair;
    private AppleOauthClient client;

    @BeforeEach
    void setUp() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        keyPair = generator.generateKeyPair();
        lenient().when(appleApi.keys()).thenReturn(keys(KEY_ID, (RSAPublicKey) keyPair.getPublic()));
        Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
        AppleProperties properties = new AppleProperties(CLIENT_ID, "TEAM", "KEY", "private", "encryption");
        client = new AppleOauthClient(new AppleJwkCache(appleApi, clock), properties, clock);
    }

    @Test
    @DisplayName("추가 claim이 없는 유효한 Apple identity token에서 subject와 정규화 이메일을 반환한다")
    void fetchReturnsSubjectAndNormalizedEmailWithoutAdditionalClaim() throws Exception {
        String token = token(KEY_ID, "User@Example.COM ", true, CLIENT_ID, NOW.plusSeconds(300));

        OAuthUserInfo info = client.fetchUserInfo(token);

        assertThat(info.subject()).isEqualTo("apple-subject");
        assertThat(info.email()).isEqualTo("user@example.com");
        assertThat(info.phone()).isNull();
    }

    @Test
    @DisplayName("검증되지 않은 이메일이나 잘못된 audience를 거절한다")
    void fetchRejectsUnverifiedEmailAndWrongAudience() throws Exception {
        assertError(
                () -> client.fetchUserInfo(token(KEY_ID, "user@example.com", false, CLIENT_ID, NOW.plusSeconds(300))),
                ErrorCode.OAUTH_AUTHENTICATION_FAILED);
        assertError(
                () -> client.fetchUserInfo(
                        token(KEY_ID, "user@example.com", true, "wrong-client", NOW.plusSeconds(300))),
                ErrorCode.OAUTH_AUTHENTICATION_FAILED);
    }

    @Test
    @DisplayName("만료된 identity token을 거절한다")
    void fetchRejectsExpiredToken() throws Exception {
        String token = token(KEY_ID, "user@example.com", true, CLIENT_ID, NOW.minusSeconds(1));

        assertError(() -> client.fetchUserInfo(token), ErrorCode.OAUTH_AUTHENTICATION_FAILED);
    }

    @Test
    @DisplayName("RS256이 아닌 algorithm의 identity token을 거절한다")
    void fetchRejectsWrongAlgorithm() {
        String token = Jwts.builder()
                .header()
                .keyId(KEY_ID)
                .and()
                .issuer("https://appleid.apple.com")
                .audience()
                .add(CLIENT_ID)
                .and()
                .subject("apple-subject")
                .claim("email", "user@example.com")
                .claim("email_verified", true)
                .expiration(Date.from(NOW.plusSeconds(300)))
                .signWith(keyPair.getPrivate(), Jwts.SIG.RS512)
                .compact();

        assertError(() -> client.fetchUserInfo(token), ErrorCode.OAUTH_AUTHENTICATION_FAILED);
    }

    @Test
    @DisplayName("Apple 공개키와 다른 키로 서명한 identity token을 거절한다")
    void fetchRejectsInvalidSignature() throws Exception {
        String token =
                tokenSignedBy(rsaKeyPair(), KEY_ID, "https://appleid.apple.com", "apple-subject", "user@example.com");

        assertError(() -> client.fetchUserInfo(token), ErrorCode.OAUTH_AUTHENTICATION_FAILED);
    }

    @Test
    @DisplayName("Apple이 아닌 issuer의 identity token을 거절한다")
    void fetchRejectsWrongIssuer() {
        String token =
                tokenSignedBy(keyPair, KEY_ID, "https://attacker.example.com", "apple-subject", "user@example.com");

        assertError(() -> client.fetchUserInfo(token), ErrorCode.OAUTH_AUTHENTICATION_FAILED);
    }

    @Test
    @DisplayName("subject나 email이 비어 있는 identity token을 거절한다")
    void fetchRejectsBlankSubjectAndEmail() {
        assertError(
                () -> client.fetchUserInfo(
                        tokenSignedBy(keyPair, KEY_ID, "https://appleid.apple.com", " ", "user@example.com")),
                ErrorCode.OAUTH_AUTHENTICATION_FAILED);
        assertError(
                () -> client.fetchUserInfo(
                        tokenSignedBy(keyPair, KEY_ID, "https://appleid.apple.com", "apple-subject", " ")),
                ErrorCode.OAUTH_AUTHENTICATION_FAILED);
    }

    @Test
    @DisplayName("JWKS를 갱신해도 찾을 수 없는 kid는 인증 실패로 거절한다")
    void fetchRejectsUnknownKidAfterOneRefresh() throws Exception {
        String token = token("unknown-key", "user@example.com", true, CLIENT_ID, NOW.plusSeconds(300));

        assertError(() -> client.fetchUserInfo(token), ErrorCode.OAUTH_AUTHENTICATION_FAILED);
        verify(appleApi, times(2)).keys();
    }

    @Test
    @DisplayName("캐시에 없는 kid는 Apple JWKS를 즉시 한 번 갱신한다")
    void unknownKidRefreshesJwksOnce() throws Exception {
        KeyPair otherPair = rsaKeyPair();
        when(appleApi.keys())
                .thenReturn(keys("other-key", (RSAPublicKey) otherPair.getPublic()))
                .thenReturn(keys(KEY_ID, (RSAPublicKey) keyPair.getPublic()));
        Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
        client = new AppleOauthClient(
                new AppleJwkCache(appleApi, clock),
                new AppleProperties(CLIENT_ID, "TEAM", "KEY", "private", "encryption"),
                clock);

        OAuthUserInfo info =
                client.fetchUserInfo(token(KEY_ID, "user@example.com", true, CLIENT_ID, NOW.plusSeconds(300)));

        assertThat(info.subject()).isEqualTo("apple-subject");
        verify(appleApi, times(2)).keys();
    }

    @Test
    @DisplayName("JWKS 연결 장애는 provider unavailable로 변환한다")
    void jwksFailureMapsToProviderUnavailable() throws Exception {
        when(appleApi.keys()).thenThrow(new ResourceAccessException("timeout"));

        assertError(
                () -> client.fetchUserInfo(token(KEY_ID, "user@example.com", true, CLIENT_ID, NOW.plusSeconds(300))),
                ErrorCode.OAUTH_PROVIDER_UNAVAILABLE);
    }

    @Test
    @DisplayName("Apple JWKS는 한 시간 동안 재사용하고 만료 후 갱신한다")
    void jwksCacheExpiresAfterOneHour() throws Exception {
        MutableClock clock = new MutableClock(NOW);
        AppleJwkCache cache = new AppleJwkCache(appleApi, clock);

        cache.get(KEY_ID);
        cache.get(KEY_ID);
        verify(appleApi, times(1)).keys();

        clock.advance(Duration.ofHours(1).plusSeconds(1));
        cache.get(KEY_ID);
        verify(appleApi, times(2)).keys();
    }

    private String token(String keyId, String email, boolean emailVerified, String audience, Instant expiration) {
        return Jwts.builder()
                .header()
                .keyId(keyId)
                .and()
                .issuer("https://appleid.apple.com")
                .audience()
                .add(audience)
                .and()
                .subject("apple-subject")
                .claim("email", email)
                .claim("email_verified", emailVerified)
                .issuedAt(Date.from(NOW.minusSeconds(10)))
                .expiration(Date.from(expiration))
                .signWith(keyPair.getPrivate(), Jwts.SIG.RS256)
                .compact();
    }

    private AppleApi.JwkSet keys(String keyId, RSAPublicKey publicKey) {
        return new AppleApi.JwkSet(List.of(new AppleApi.Jwk(
                "RSA",
                keyId,
                "RS256",
                Base64.getUrlEncoder()
                        .withoutPadding()
                        .encodeToString(unsigned(publicKey.getModulus().toByteArray())),
                Base64.getUrlEncoder()
                        .withoutPadding()
                        .encodeToString(unsigned(publicKey.getPublicExponent().toByteArray())))));
    }

    private String tokenSignedBy(KeyPair signingKey, String keyId, String issuer, String subject, String email) {
        return Jwts.builder()
                .header()
                .keyId(keyId)
                .and()
                .issuer(issuer)
                .audience()
                .add(CLIENT_ID)
                .and()
                .subject(subject)
                .claim("email", email)
                .claim("email_verified", true)
                .issuedAt(Date.from(NOW.minusSeconds(10)))
                .expiration(Date.from(NOW.plusSeconds(300)))
                .signWith(signingKey.getPrivate(), Jwts.SIG.RS256)
                .compact();
    }

    private byte[] unsigned(byte[] value) {
        if (value.length > 1 && value[0] == 0) {
            return java.util.Arrays.copyOfRange(value, 1, value.length);
        }
        return value;
    }

    private KeyPair rsaKeyPair() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        return generator.generateKeyPair();
    }

    private void assertError(Runnable action, ErrorCode errorCode) {
        assertThatThrownBy(action::run)
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(errorCode);
    }

    private static final class MutableClock extends Clock {

        private Instant instant;

        private MutableClock(Instant instant) {
            this.instant = instant;
        }

        private void advance(Duration duration) {
            instant = instant.plus(duration);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return instant;
        }
    }
}

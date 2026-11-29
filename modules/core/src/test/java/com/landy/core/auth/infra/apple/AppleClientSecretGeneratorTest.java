package com.landy.core.auth.infra.apple;

import static org.assertj.core.api.Assertions.assertThat;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.ECPublicKey;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.Date;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jws;
import io.jsonwebtoken.Jwts;

class AppleClientSecretGeneratorTest {

    private static final Instant NOW = Instant.parse("2026-08-26T00:00:00Z");

    @Test
    @DisplayName("Apple client secret은 ES256 header와 5분 수명의 필수 claim을 담는다")
    void generateCreatesExpectedJwt() throws Exception {
        KeyPairGenerator keyPairGenerator = KeyPairGenerator.getInstance("EC");
        keyPairGenerator.initialize(256);
        KeyPair keyPair = keyPairGenerator.generateKeyPair();
        AppleProperties properties = new AppleProperties(
                "com.landy.app",
                "TEAM123",
                "KEY123",
                Base64.getEncoder().encodeToString(keyPair.getPrivate().getEncoded()),
                Base64.getEncoder().encodeToString(new byte[32]));
        AppleClientSecretGenerator generator =
                new AppleClientSecretGenerator(properties, Clock.fixed(NOW, ZoneOffset.UTC));

        String clientSecret = generator.generate();

        Jws<Claims> parsed = Jwts.parser()
                .verifyWith((ECPublicKey) keyPair.getPublic())
                .clock(() -> Date.from(NOW))
                .build()
                .parseSignedClaims(clientSecret);
        assertThat(parsed.getHeader().getKeyId()).isEqualTo("KEY123");
        assertThat(parsed.getPayload().getIssuer()).isEqualTo("TEAM123");
        assertThat(parsed.getPayload().getSubject()).isEqualTo("com.landy.app");
        assertThat(parsed.getPayload().getAudience()).containsExactly("https://appleid.apple.com");
        assertThat(parsed.getPayload().getIssuedAt()).isEqualTo(Date.from(NOW));
        assertThat(parsed.getPayload().getExpiration()).isEqualTo(Date.from(NOW.plusSeconds(300)));
    }

    @Test
    @DisplayName("base64로 감싼 Apple p8 PEM 전체에서도 client secret을 생성한다")
    void generateAcceptsBase64EncodedPem() throws Exception {
        KeyPairGenerator keyPairGenerator = KeyPairGenerator.getInstance("EC");
        keyPairGenerator.initialize(256);
        KeyPair keyPair = keyPairGenerator.generateKeyPair();
        String body = Base64.getMimeEncoder(64, "\n".getBytes())
                .encodeToString(keyPair.getPrivate().getEncoded());
        String pem = "-----BEGIN PRIVATE KEY-----\n" + body + "\n-----END PRIVATE KEY-----\n";
        AppleProperties properties = new AppleProperties(
                "com.landy.app",
                "TEAM123",
                "KEY123",
                Base64.getEncoder().encodeToString(pem.getBytes(java.nio.charset.StandardCharsets.UTF_8)),
                Base64.getEncoder().encodeToString(new byte[32]));
        AppleClientSecretGenerator generator =
                new AppleClientSecretGenerator(properties, Clock.fixed(NOW, ZoneOffset.UTC));

        String clientSecret = generator.generate();

        Jws<Claims> parsed = Jwts.parser()
                .verifyWith((ECPublicKey) keyPair.getPublic())
                .clock(() -> Date.from(NOW))
                .build()
                .parseSignedClaims(clientSecret);
        assertThat(parsed.getHeader().getKeyId()).isEqualTo("KEY123");
    }
}

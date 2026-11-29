package com.landy.admin.infra.apple;

import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.interfaces.ECPrivateKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.Date;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

import io.jsonwebtoken.Jwts;

import com.landy.admin.global.config.AdminClockConfig;

/**
 * Apple 토큰 API를 부를 때마다 쓰는 client secret(ES256 JWT)을 만든다.
 *
 * <p>Apple이 요구하는 형식이다: header {@code kid}=키 ID, {@code iss}=팀 ID, {@code sub}=클라이언트 ID,
 * {@code aud}=https://appleid.apple.com, 초 단위로 자른 {@code iat}, {@code exp}=iat+300초. 개인키는 PKCS#8 DER 또는 PEM을
 * base64로 감싼 값이며 읽을 수 없으면 기동을 실패시킨다.
 */
@Component
public class AdminAppleClientSecretGenerator {

    private static final String APPLE_ISSUER = "https://appleid.apple.com";

    private final AdminAppleProperties properties;
    private final Clock clock;
    private final ECPrivateKey privateKey;

    public AdminAppleClientSecretGenerator(
            AdminAppleProperties properties, @Qualifier(AdminClockConfig.ADMIN_CLOCK) Clock clock) {
        this.properties = properties;
        this.clock = clock;
        this.privateKey = parsePrivateKey(properties.getPrivateKeyBase64());
    }

    public String generate() {
        Instant issuedAt = clock.instant().truncatedTo(ChronoUnit.SECONDS);
        return Jwts.builder()
                .header()
                .keyId(properties.getKeyId())
                .and()
                .issuer(properties.getTeamId())
                .subject(properties.getClientId())
                .audience()
                .add(APPLE_ISSUER)
                .and()
                .issuedAt(Date.from(issuedAt))
                .expiration(Date.from(issuedAt.plusSeconds(300)))
                .signWith(privateKey, Jwts.SIG.ES256)
                .compact();
    }

    private static ECPrivateKey parsePrivateKey(String base64PrivateKey) {
        try {
            byte[] configured = Base64.getDecoder().decode(base64PrivateKey);
            byte[] encoded = decodePemIfNecessary(configured);
            KeyFactory keyFactory = KeyFactory.getInstance("EC");
            PKCS8EncodedKeySpec keySpec = new PKCS8EncodedKeySpec(encoded);
            return (ECPrivateKey) keyFactory.generatePrivate(keySpec);
        } catch (Exception e) {
            throw new IllegalArgumentException("Invalid Apple private key", e);
        }
    }

    private static byte[] decodePemIfNecessary(byte[] configured) {
        String value = new String(configured, StandardCharsets.UTF_8);
        if (!value.contains("-----BEGIN PRIVATE KEY-----")) {
            return configured;
        }
        String body = value.replace("-----BEGIN PRIVATE KEY-----", "")
                .replace("-----END PRIVATE KEY-----", "")
                .replaceAll("\\s", "");
        return Base64.getDecoder().decode(body);
    }
}

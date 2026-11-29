package com.landy.core.auth.infra.apple;

import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.interfaces.ECPrivateKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.Date;

import io.jsonwebtoken.Jwts;

public class AppleClientSecretGenerator {

    private static final String APPLE_ISSUER = "https://appleid.apple.com";

    private final AppleProperties properties;
    private final Clock clock;
    private final ECPrivateKey privateKey;

    public AppleClientSecretGenerator(AppleProperties properties, Clock clock) {
        this.properties = properties;
        this.clock = clock;
        this.privateKey = parsePrivateKey(properties.privateKeyBase64());
    }

    public String generate() {
        Instant issuedAt = clock.instant().truncatedTo(ChronoUnit.SECONDS);
        return Jwts.builder()
                .header()
                .keyId(properties.keyId())
                .and()
                .issuer(properties.teamId())
                .subject(properties.clientId())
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

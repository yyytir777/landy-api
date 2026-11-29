package com.landy.core.translation.implementation;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.util.Base64;
import java.util.UUID;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;

/** 계정과 첫 분석의 언어만 서명한다. 원문·편집본은 토큰에 들어가지 않는다. */
@Component
public class TranslationTokenManager {

    private static final String PURPOSE = "landy-translation-v1";
    private static final String ALGORITHM = "HmacSHA256";
    private final Clock clock;
    private final byte[] currentKey;
    private final byte[] previousKey;
    private final Duration validity;

    public TranslationTokenManager(
            Clock clock,
            @Value("${message-translation.signing-secret}") String signingSecret,
            @Value("${message-translation.previous-signing-secret}") String previousSigningSecret,
            @Value("${message-translation.token-validity}") Duration validity) {
        this.clock = clock;
        this.currentKey = key(signingSecret);
        this.previousKey = key(previousSigningSecret);
        if (validity.compareTo(Duration.ofSeconds(1)) < 0) {
            throw new IllegalArgumentException("Translation validity must be at least one second");
        }
        this.validity = validity;
    }

    public void requireConfigured() {
        if (currentKey.length == 0) {
            throw BusinessException.of(ErrorCode.TRANSLATION_UNAVAILABLE);
        }
    }

    public String issue(Long userId, String languageTag) {
        requireConfigured();
        long issued = clock.instant().getEpochSecond();
        String payload = String.join(
                "|",
                PURPOSE,
                userId.toString(),
                languageTag,
                Long.toString(issued),
                Long.toString(issued + validity.toSeconds()),
                UUID.randomUUID().toString());
        byte[] data = payload.getBytes(StandardCharsets.UTF_8);
        Base64.Encoder encoder = Base64.getUrlEncoder().withoutPadding();
        return encoder.encodeToString(data) + "." + encoder.encodeToString(signature(currentKey, data));
    }

    public String verify(Long userId, String token) {
        requireConfigured();
        try {
            String[] segments = token.split("\\.", -1);
            if (segments.length != 2) {
                throw invalid();
            }
            Base64.Decoder decoder = Base64.getUrlDecoder();
            byte[] payload = decoder.decode(segments[0]);
            byte[] signed = decoder.decode(segments[1]);
            Base64.Encoder encoder = Base64.getUrlEncoder().withoutPadding();
            if (!encoder.encodeToString(payload).equals(segments[0])
                    || !encoder.encodeToString(signed).equals(segments[1])) {
                throw invalid();
            }
            if (!MessageDigest.isEqual(signed, signature(currentKey, payload))
                    && (previousKey.length == 0 || !MessageDigest.isEqual(signed, signature(previousKey, payload)))) {
                throw invalid();
            }
            String[] fields = new String(payload, StandardCharsets.UTF_8).split("\\|", -1);
            if (fields.length != 6
                    || !PURPOSE.equals(fields[0])
                    || !userId.toString().equals(fields[1])) {
                throw invalid();
            }
            if (clock.instant().getEpochSecond() >= Long.parseLong(fields[4])) {
                throw BusinessException.of(ErrorCode.TRANSLATION_CONTEXT_EXPIRED);
            }
            return fields[2];
        } catch (IllegalArgumentException ignored) {
            throw invalid();
        }
    }

    private static byte[] key(String secret) {
        byte[] bytes = secret.getBytes(StandardCharsets.UTF_8);
        if (bytes.length != 0 && bytes.length < 32) {
            throw new IllegalArgumentException("Translation signing keys must have at least 32 UTF-8 bytes");
        }
        return bytes;
    }

    private static byte[] signature(byte[] key, byte[] message) {
        try {
            Mac mac = Mac.getInstance(ALGORITHM);
            mac.init(new SecretKeySpec(key, ALGORITHM));
            return mac.doFinal(message);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(ALGORITHM, e);
        }
    }

    private static BusinessException invalid() {
        return BusinessException.of(ErrorCode.TRANSLATION_CONTEXT_INVALID);
    }
}

package com.landy.core.auth.infra.apple;

import java.math.BigInteger;
import java.security.KeyFactory;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.RSAPublicKeySpec;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;

import org.springframework.util.StringUtils;
import org.springframework.web.client.RestClientException;

import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;

public class AppleJwkCache {

    private static final Duration CACHE_TTL = Duration.ofHours(1);

    private final AppleApi appleApi;
    private final Clock clock;

    private Map<String, RSAPublicKey> keys = Map.of();
    private Instant loadedAt;

    public AppleJwkCache(AppleApi appleApi, Clock clock) {
        this.appleApi = appleApi;
        this.clock = clock;
    }

    public synchronized RSAPublicKey get(String keyId) {
        if (!StringUtils.hasText(keyId)) {
            throw BusinessException.of(ErrorCode.OAUTH_AUTHENTICATION_FAILED);
        }
        if (loadedAt == null || !clock.instant().isBefore(loadedAt.plus(CACHE_TTL))) {
            refresh();
        }
        RSAPublicKey key = keys.get(keyId);
        if (key == null) {
            refresh();
            key = keys.get(keyId);
        }
        if (key == null) {
            throw BusinessException.of(ErrorCode.OAUTH_AUTHENTICATION_FAILED);
        }
        return key;
    }

    private void refresh() {
        try {
            AppleApi.JwkSet response = appleApi.keys();
            if (response == null || response.keys() == null) {
                throw BusinessException.of(ErrorCode.OAUTH_AUTHENTICATION_FAILED);
            }
            Map<String, RSAPublicKey> refreshed = new HashMap<>();
            for (AppleApi.Jwk jwk : response.keys()) {
                if (jwk != null && "RSA".equals(jwk.kty()) && "RS256".equals(jwk.alg())) {
                    RSAPublicKey publicKey = toPublicKey(jwk);
                    refreshed.put(jwk.kid(), publicKey);
                }
            }
            keys = Map.copyOf(refreshed);
            loadedAt = clock.instant();
        } catch (BusinessException e) {
            throw e;
        } catch (RestClientException e) {
            throw BusinessException.of(ErrorCode.OAUTH_PROVIDER_UNAVAILABLE);
        } catch (RuntimeException e) {
            throw BusinessException.of(ErrorCode.OAUTH_AUTHENTICATION_FAILED);
        }
    }

    private RSAPublicKey toPublicKey(AppleApi.Jwk jwk) {
        try {
            byte[] modulusBytes = Base64.getUrlDecoder().decode(jwk.n());
            BigInteger modulus = new BigInteger(1, modulusBytes);
            byte[] exponentBytes = Base64.getUrlDecoder().decode(jwk.e());
            BigInteger exponent = new BigInteger(1, exponentBytes);
            KeyFactory keyFactory = KeyFactory.getInstance("RSA");
            RSAPublicKeySpec keySpec = new RSAPublicKeySpec(modulus, exponent);
            return (RSAPublicKey) keyFactory.generatePublic(keySpec);
        } catch (Exception e) {
            throw new IllegalArgumentException("Invalid Apple JWK", e);
        }
    }
}

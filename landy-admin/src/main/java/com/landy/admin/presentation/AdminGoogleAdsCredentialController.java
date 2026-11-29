package com.landy.admin.presentation;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.landy.admin.global.auth.AdminUserId;
import com.landy.admin.global.exception.AdminErrorCode;
import com.landy.admin.global.exception.AdminException;
import com.landy.admin.infra.googleads.AdminGoogleAdsCredentialCipher;
import com.landy.admin.infra.persistence.AdminGoogleAdsCredentialRepository;

/** Next.js 서버 전용 경계다. 관리자 JWT에 더해 브라우저에 배포하지 않는 서버 비밀키가 모두 필요하다. */
@RestController
@Validated
@RequestMapping("/v1/admin/integrations/google-ads/credential")
public class AdminGoogleAdsCredentialController {
    private final AdminGoogleAdsCredentialRepository repository;
    private final AdminGoogleAdsCredentialCipher cipher;
    private final String serverSecret;

    public AdminGoogleAdsCredentialController(
            AdminGoogleAdsCredentialRepository repository,
            AdminGoogleAdsCredentialCipher cipher,
            @Value("${google-ads.credential-store-secret:}") String serverSecret) {
        this.repository = repository;
        this.cipher = cipher;
        this.serverSecret = serverSecret;
    }

    @GetMapping
    public ResponseEntity<Credential> read(
            @RequestHeader(value = "X-Google-Ads-Store-Secret", required = false) String secret,
            @RequestParam @NotBlank @Size(max = 512) String clientId,
            @RequestParam @Pattern(regexp = "[0-9]{10}") String customerId,
            @AdminUserId Long adminId) {
        authorize(secret);
        String key = key(clientId, customerId);
        String token =
                repository.find(key).map(value -> cipher.decrypt(value, key)).orElse(null);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new Credential(adminId.toString(), token));
    }

    @PutMapping
    public ResponseEntity<Void> write(
            @RequestHeader(value = "X-Google-Ads-Store-Secret", required = false) String secret,
            @RequestBody @Valid SaveCredential request,
            @AdminUserId Long adminId) {
        authorize(secret);
        if (request.refreshToken() == null
                || request.refreshToken().isBlank()
                || request.refreshToken().length() > 8192) {
            // 공용 개발용 validation 로그의 rejectedValue에도 토큰을 넣지 않는다.
            throw AdminException.of(AdminErrorCode.INVALID_REQUEST, "Google Ads 연결 정보가 올바르지 않습니다.");
        }
        String key = key(request.clientId(), request.customerId());
        repository.save(key, cipher.encrypt(request.refreshToken(), key), adminId);
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }

    private void authorize(String supplied) {
        if (serverSecret.length() < 32) {
            throw AdminException.of(AdminErrorCode.INTERNAL_ERROR, "Google Ads 토큰 저장 설정을 확인하세요.");
        }
        if (supplied == null
                || !MessageDigest.isEqual(
                        serverSecret.getBytes(StandardCharsets.UTF_8), supplied.getBytes(StandardCharsets.UTF_8))) {
            throw AdminException.of(AdminErrorCode.ADMIN_FORBIDDEN);
        }
    }

    private static String key(String clientId, String customerId) {
        try {
            return HexFormat.of()
                    .formatHex(MessageDigest.getInstance("SHA-256")
                            .digest((clientId + "\n" + customerId).getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable");
        }
    }

    public record SaveCredential(
            @NotBlank @Size(max = 512) String clientId,
            @NotBlank @Pattern(regexp = "[0-9]{10}") String customerId,
            String refreshToken) {
        @Override
        public String toString() {
            return "SaveCredential[redacted]";
        }
    }

    public record Credential(String actingAdminId, String refreshToken) {
        @Override
        public String toString() {
            return "Credential[redacted]";
        }
    }
}

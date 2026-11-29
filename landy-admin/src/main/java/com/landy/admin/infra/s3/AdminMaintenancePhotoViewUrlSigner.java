package com.landy.admin.infra.s3;

import java.net.URI;
import java.time.Clock;
import java.time.Duration;

import jakarta.annotation.PreDestroy;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Configuration;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import software.amazon.awssdk.services.s3.presigner.model.GetObjectPresignRequest;
import software.amazon.awssdk.services.s3.presigner.model.PresignedGetObjectRequest;

import com.landy.admin.application.dto.AdminMaintenancePhotoViewResponse;
import com.landy.admin.global.config.AdminClockConfig;

/**
 * 집수리 사진의 짧은 열람 GET URL을 서명한다. 사용자 경로·배치와 같은 {@code maintenance.storage.*} 키로 같은 bucket·region·
 * endpoint를 쓰며, 관리자 전용 키는 두지 않는다.
 *
 * <p>서명기는 빈으로 노출하지 않고 이 클래스가 직접 만들고 닫는다. 같은 컨텍스트에 계약서 저장소의 {@code S3Presigner} 빈이 있어
 * 두 번째 빈을 두면 타입 주입이 모호해진다. bucket이 비어 있으면 서명기를 만들지 않고 열람 요청마다 저장소 장애로 응답한다.
 * 유효 기간이 0 이하이거나 5분을 넘으면 기동을 실패시킨다.
 */
@Component
public class AdminMaintenancePhotoViewUrlSigner {

    private static final Duration MAX_TTL = Duration.ofMinutes(5);

    private final S3Presigner signer;
    private final String bucket;
    private final Duration ttl;
    private final Clock clock;
    private DefaultCredentialsProvider credentials;

    @Autowired
    public AdminMaintenancePhotoViewUrlSigner(
            @Value("${maintenance.storage.bucket:}") String bucket,
            @Value("${maintenance.storage.region:ap-northeast-2}") String region,
            @Value("${maintenance.storage.endpoint:}") String endpoint,
            @Value("${maintenance.storage.read-ttl:5m}") Duration ttl,
            @Qualifier(AdminClockConfig.ADMIN_CLOCK) Clock clock) {
        this.bucket = bucket;
        this.ttl = validTtl(ttl);
        this.clock = clock;
        if (bucket.isBlank()) {
            signer = null;
            return;
        }
        credentials = DefaultCredentialsProvider.builder().build();
        S3Presigner.Builder presigner =
                S3Presigner.builder().region(Region.of(region)).credentialsProvider(credentials);
        if (!endpoint.isBlank()) {
            // 로컬 S3 호환 저장소는 bucket 하위 도메인을 쓰지 않으므로 경로 방식으로 서명한다.
            presigner
                    .endpointOverride(URI.create(endpoint))
                    .serviceConfiguration(S3Configuration.builder()
                            .pathStyleAccessEnabled(true)
                            .build());
        }
        signer = presigner.build();
    }

    AdminMaintenancePhotoViewUrlSigner(S3Presigner signer, String bucket, Duration ttl, Clock clock) {
        this.signer = signer;
        this.bucket = bucket;
        this.ttl = validTtl(ttl);
        this.clock = clock;
    }

    /**
     * 첨부 완료 때 확정한 객체 버전으로 브라우저 표시용 GET URL을 서명한다. 버전이 없으면 버전 없이 서명한다. 만료 시각은 서명 결과가
     * 아니라 관리자 Clock의 현재 시각에 유효 기간을 더한 값이다. 저장소 미설정은 {@link IllegalStateException}이다.
     */
    public AdminMaintenancePhotoViewResponse sign(String storageKey, String objectVersionId) {
        if (signer == null || bucket.isBlank()) throw new IllegalStateException("Maintenance storage unavailable");
        GetObjectRequest.Builder object =
                GetObjectRequest.builder().bucket(bucket).key(storageKey).responseContentDisposition("inline");
        if (objectVersionId != null) object.versionId(objectVersionId);
        PresignedGetObjectRequest signed = signer.presignGetObject(GetObjectPresignRequest.builder()
                .getObjectRequest(object.build())
                .signatureDuration(ttl)
                .build());
        return new AdminMaintenancePhotoViewResponse(
                signed.url().toString(), clock.instant().plus(ttl));
    }

    private static Duration validTtl(Duration value) {
        if (value == null || value.isNegative() || value.isZero() || value.compareTo(MAX_TTL) > 0)
            throw new IllegalArgumentException("Maintenance read TTL must be positive and at most five minutes");
        return value;
    }

    @PreDestroy
    public void close() {
        if (signer != null) signer.close();
        if (credentials != null) credentials.close();
    }
}

package com.landy.admin.infra.s3;

import java.time.Duration;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.util.Assert;

import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import software.amazon.awssdk.services.s3.presigner.model.GetObjectPresignRequest;
import software.amazon.awssdk.services.s3.presigner.model.PresignedGetObjectRequest;

import com.landy.contractocr.infra.s3.ContractOcrAwsClients;
import com.landy.contractocr.infra.s3.ContractOcrS3Properties;

/**
 * 어드민 검수용 계약서 원본 열람 presigned GET URL을 발급한다. 서명기와 bucket은 contract-ocr 계약서 S3 설정을 공유한다.
 * TTL은 contract-ocr.s3.view-url-ttl로 조정한다. 검수 시간과 URL 유출 노출 창의 균형점이다.
 *
 * <p>통합 실행의 사용자 경로가 {@code S3Presigner}를 타입으로 주입받으므로 서명기를 빈으로 받지 않고 contract-ocr가 소유한
 * client 묶음에서 꺼낸다.
 */
@Component
public class AdminContractSourceViewUrlIssuer {

    private final S3Presigner presigner;
    private final String bucket;
    private final Duration viewUrlTtl;

    @Autowired
    public AdminContractSourceViewUrlIssuer(
            ContractOcrAwsClients contractOcrAwsClients,
            ContractOcrS3Properties contractOcrS3Properties,
            @Value("${contract-ocr.s3.view-url-ttl:10m}") Duration viewUrlTtl) {
        this(contractOcrAwsClients.presigner(), contractOcrS3Properties.getBucket(), viewUrlTtl);
    }

    AdminContractSourceViewUrlIssuer(S3Presigner presigner, String bucket, Duration viewUrlTtl) {
        Assert.isTrue(
                viewUrlTtl != null && !viewUrlTtl.isZero() && !viewUrlTtl.isNegative(),
                "contract-ocr.s3.view-url-ttl은 양수여야 합니다.");
        this.presigner = presigner;
        this.bucket = bucket;
        this.viewUrlTtl = viewUrlTtl;
    }

    /** 제출로 고정한 객체 버전을 열람 대상으로 서명해 이후 같은 key의 변경이 검수 화면에 섞이지 않게 한다. */
    public AdminContractPresignedViewUrl issue(String objectKey, String objectVersionId) {
        GetObjectRequest.Builder request =
                GetObjectRequest.builder().bucket(bucket).key(objectKey);
        if (objectVersionId != null && !objectVersionId.isBlank()) {
            request.versionId(objectVersionId);
        }
        PresignedGetObjectRequest presigned = presigner.presignGetObject(GetObjectPresignRequest.builder()
                .signatureDuration(viewUrlTtl)
                .getObjectRequest(request.build())
                .build());
        return new AdminContractPresignedViewUrl(presigned.url().toString(), presigned.expiration());
    }
}

package com.landy.core.rental.contract.infra.s3;

import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;
import software.amazon.awssdk.services.s3.model.ChecksumAlgorithm;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.ServerSideEncryption;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import software.amazon.awssdk.services.s3.presigner.model.PresignedPutObjectRequest;
import software.amazon.awssdk.services.s3.presigner.model.PutObjectPresignRequest;

import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;
import com.landy.usecases.rental.contract.application.dto.ContractUploadDescriptor;

/** 계약서 원본의 크기·내용·암호화 조건을 서명하고 같은 key의 PUT 재업로드를 막는 업로드 링크를 발급한다. */
@Component
@RequiredArgsConstructor
public class ContractPutUploadDescriptorIssuer {

    private final S3Presigner s3Presigner;
    private final ContractS3Properties contractS3Properties;
    private final Clock clock;

    /** 작업 만료를 넘지 않는 PUT 링크와 필수 헤더를 제공한다. 제출 시 해당 원본 버전을 별도로 검증한다. */
    public ContractUploadDescriptor issue(
            String objectKey, String contentType, long contentLength, String checksumSha256, Instant jobExpiresAt) {
        Instant issuedAt = clock.instant();
        Instant expiresAt = issuedAt.plus(contractS3Properties.getUploadDescriptorTtl());
        if (expiresAt.isAfter(jobExpiresAt)) {
            expiresAt = jobExpiresAt;
        }
        // SigV4의 만료 단위는 초다. 남은 시간을 내림해 작업 만료 후까지 사용 가능한 서명을 만들지 않는다.
        Duration signatureDuration = Duration.between(issuedAt, expiresAt).truncatedTo(ChronoUnit.SECONDS);
        if (signatureDuration.isZero() || signatureDuration.isNegative()) {
            throw BusinessException.of(ErrorCode.CONTRACT_OCR_JOB_NOT_COMMITTABLE);
        }
        Instant uploadExpiresAt = issuedAt.plus(signatureDuration);
        PutObjectRequest objectRequest = PutObjectRequest.builder()
                .bucket(contractS3Properties.getBucket())
                .key(objectKey)
                .contentType(contentType)
                .contentLength(contentLength)
                .checksumAlgorithm(ChecksumAlgorithm.SHA256)
                .checksumSHA256(checksumSha256)
                .serverSideEncryption(ServerSideEncryption.AWS_KMS)
                .ssekmsKeyId(contractS3Properties.getKmsKeyId())
                .tagging(contractS3Properties.getTemporaryTag())
                .ifNoneMatch("*")
                .build();
        PutObjectPresignRequest presignRequest = PutObjectPresignRequest.builder()
                .putObjectRequest(objectRequest)
                .signatureDuration(signatureDuration)
                .build();
        PresignedPutObjectRequest signedRequest = s3Presigner.presignPutObject(presignRequest);
        Map<String, String> headers = new LinkedHashMap<>();
        signedRequest.signedHeaders().forEach((name, values) -> {
            if (!name.equalsIgnoreCase("host")) {
                headers.put(name.toLowerCase(Locale.ROOT), String.join(",", values));
            }
        });
        URI uploadUrl = URI.create(signedRequest.url().toString());
        return ContractUploadDescriptor.ofPut(uploadUrl, headers, uploadExpiresAt);
    }
}

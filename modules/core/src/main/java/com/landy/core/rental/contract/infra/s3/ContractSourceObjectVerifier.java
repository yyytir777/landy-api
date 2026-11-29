package com.landy.core.rental.contract.infra.s3;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import jakarta.annotation.PreDestroy;

import org.springframework.stereotype.Component;

import software.amazon.awssdk.core.exception.SdkClientException;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.ChecksumMode;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadObjectResponse;
import software.amazon.awssdk.services.s3.model.S3Exception;
import software.amazon.awssdk.services.s3.model.ServerSideEncryption;

import com.landy.core.rental.contract.application.ContractSourceVerifier;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;
import com.landy.usecases.rental.contract.application.ContractAdmissionExceededException;
import com.landy.usecases.rental.contract.application.ContractStorageUnavailableException;
import com.landy.usecases.rental.contract.application.readmodel.ContractJobSnapshot;
import com.landy.usecases.rental.contract.application.readmodel.ContractSourceSnapshot;

/**
 * commit 시 업로드된 원본 source object의 S3 metadata와 checksum을 병렬 HEAD로 검증한다.
 */
@Component
public class ContractSourceObjectVerifier implements ContractSourceVerifier {

    private final S3Client s3Client;
    private final ContractS3Properties properties;
    private final ExecutorService headExecutor;
    private final Semaphore commitPermits;

    public ContractSourceObjectVerifier(S3Client s3Client, ContractS3Properties properties) {
        this.s3Client = s3Client;
        this.properties = properties;
        this.headExecutor = Executors.newFixedThreadPool(
                properties.getHeadConcurrency(),
                Thread.ofPlatform().name("contract-s3-head-", 0).factory());
        this.commitPermits = new Semaphore(properties.getMaxConcurrentCommits());
    }

    public void verifyAll(ContractJobSnapshot job, Map<String, String> versionIdsBySourceId) {
        if (!commitPermits.tryAcquire()) {
            throw new ContractAdmissionExceededException(
                    ErrorCode.CONTRACT_OCR_COMMIT_CAPACITY_EXCEEDED, properties.getCommitRetryAfter());
        }

        List<CompletableFuture<Void>> futures = new ArrayList<>();
        try {
            job.documents().stream()
                    .flatMap(document -> document.sources().stream())
                    .forEach(source -> futures.add(CompletableFuture.runAsync(
                            () -> verify(source, versionIdsBySourceId.get(source.sourceId())), headExecutor)));
            CompletableFuture.allOf(futures.toArray(CompletableFuture[]::new))
                    .get(properties.getCommitTimeout().toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw unavailable(exception);
        } catch (TimeoutException exception) {
            throw unavailable(exception);
        } catch (java.util.concurrent.ExecutionException exception) {
            throw propagate(exception.getCause());
        } finally {
            futures.forEach(future -> future.cancel(true));
            commitPermits.release();
        }
    }

    @PreDestroy
    void close() {
        headExecutor.shutdownNow();
    }

    /** 최신 객체를 한 번 조회해 원본 조건을 검증하고 그 응답의 버전을 반환한다. 이후 제출은 이 버전을 다시 검증한다. */
    @Override
    public String verifyUploaded(ContractSourceSnapshot source) {
        HeadObjectResponse uploadedObject = readVerifiedObject(source, null);
        return uploadedObject.versionId();
    }

    private void verify(ContractSourceSnapshot source, String versionId) {
        HeadObjectResponse uploadedObject = readVerifiedObject(source, versionId);
        if (!Objects.equals(uploadedObject.versionId(), versionId)) {
            throw BusinessException.of(ErrorCode.CONTRACT_OCR_UPLOAD_INVALID);
        }
    }

    private HeadObjectResponse readVerifiedObject(ContractSourceSnapshot source, String versionId) {
        try {
            HeadObjectRequest request = HeadObjectRequest.builder()
                    .bucket(properties.getBucket())
                    .key(source.objectKey())
                    .versionId(versionId)
                    .checksumMode(ChecksumMode.ENABLED)
                    .build();
            HeadObjectResponse response = s3Client.headObject(request);
            if (response.versionId() == null
                    || response.versionId().isBlank()
                    || "null".equals(response.versionId())
                    || !Objects.equals(response.checksumSHA256(), source.checksumSha256())
                    || !Objects.equals(response.contentType(), source.contentType())
                    || !Objects.equals(response.contentLength(), source.contentLength())
                    || response.serverSideEncryption() != ServerSideEncryption.AWS_KMS
                    || !Objects.equals(response.ssekmsKeyId(), properties.getKmsKeyId())) {
                throw BusinessException.of(ErrorCode.CONTRACT_OCR_UPLOAD_INVALID);
            }
            return response;
        } catch (S3Exception exception) {
            if (exception.statusCode() < 500 && exception.statusCode() != 429) {
                throw BusinessException.of(ErrorCode.CONTRACT_OCR_UPLOAD_INVALID);
            }
            throw unavailable(exception);
        } catch (SdkClientException exception) {
            throw unavailable(exception);
        }
    }

    private RuntimeException propagate(Throwable cause) {
        Throwable current = cause;
        while (current instanceof CompletionException && current.getCause() != null) {
            current = current.getCause();
        }
        if (current instanceof RuntimeException runtimeException) {
            return runtimeException;
        }
        return unavailable(current);
    }

    private ContractStorageUnavailableException unavailable(Throwable cause) {
        Duration retryAfter = properties.getCommitRetryAfter();
        return new ContractStorageUnavailableException(retryAfter, cause);
    }
}

package com.landy.core.rental.contract.infra.s3;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;

import software.amazon.awssdk.core.exception.SdkClientException;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.ChecksumMode;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadObjectResponse;
import software.amazon.awssdk.services.s3.model.S3Exception;
import software.amazon.awssdk.services.s3.model.ServerSideEncryption;

import com.landy.core.fixture.ContractS3PropertiesFixture;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;
import com.landy.usecases.rental.contract.application.ContractStorageUnavailableException;
import com.landy.usecases.rental.contract.application.readmodel.ContractDocumentSnapshot;
import com.landy.usecases.rental.contract.application.readmodel.ContractJobSnapshot;
import com.landy.usecases.rental.contract.application.readmodel.ContractSourceSnapshot;
import com.landy.usecases.rental.contract.application.type.ExternalContractJobStatus;
import com.landy.usecases.rental.contract.application.type.ExternalContractSourceStatus;

class ContractSourceObjectVerifierTest {

    private static final Instant NOW = Instant.parse("2026-09-30T01:00:00Z");
    private static final String KMS_KEY = "arn:aws:kms:ap-northeast-2:123456789012:key/contracts";
    private static final String CHECKSUM = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=";

    private final S3Client s3Client = mock(S3Client.class);
    private final ContractS3Properties properties = ContractS3PropertiesFixture.of("contract-bucket", KMS_KEY);
    private final ContractSourceObjectVerifier verifier = new ContractSourceObjectVerifier(s3Client, properties);
    private final ContractSourceSnapshot source = new ContractSourceSnapshot(
            "source",
            0,
            ExternalContractSourceStatus.AWAITING_UPLOAD,
            "image/jpeg",
            123L,
            CHECKSUM,
            "owned/source",
            null);

    @AfterEach
    void closeVerifier() {
        verifier.close();
    }

    @Test
    void recoversTheValidatedVersionWithOneHeadOfTheRecordedKey() {
        when(s3Client.headObject(any(HeadObjectRequest.class)))
                .thenReturn(validObject().build());

        assertThat(verifier.verifyUploaded(source)).isEqualTo("uploaded-version");

        ArgumentCaptor<HeadObjectRequest> request = ArgumentCaptor.forClass(HeadObjectRequest.class);
        verify(s3Client).headObject(request.capture());
        assertThat(request.getValue().bucket()).isEqualTo("contract-bucket");
        assertThat(request.getValue().key()).isEqualTo("owned/source");
        assertThat(request.getValue().versionId()).isNull();
        assertThat(request.getValue().checksumMode()).isEqualTo(ChecksumMode.ENABLED);
        verifyNoMoreInteractions(s3Client);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", "null"})
    void rejectsObjectsWithoutAPinnableVersion(String versionId) {
        when(s3Client.headObject(any(HeadObjectRequest.class)))
                .thenReturn(validObject().versionId(versionId).build());

        assertInvalidUpload(() -> verifier.verifyUploaded(source));
    }

    @ParameterizedTest
    @MethodSource("invalidObjectMetadata")
    void rejectsMetadataThatDiffersFromTheUploadIntent(HeadObjectResponse response) {
        when(s3Client.headObject(any(HeadObjectRequest.class))).thenReturn(response);

        assertInvalidUpload(() -> verifier.verifyUploaded(source));
    }

    @ParameterizedTest
    @ValueSource(ints = {403, 404})
    void rejectsMissingOrInaccessibleObjects(int statusCode) {
        when(s3Client.headObject(any(HeadObjectRequest.class)))
                .thenThrow(S3Exception.builder().statusCode(statusCode).build());

        assertInvalidUpload(() -> verifier.verifyUploaded(source));
    }

    @ParameterizedTest
    @ValueSource(ints = {429, 500, 503})
    void keepsStorageFailuresRetryable(int statusCode) {
        when(s3Client.headObject(any(HeadObjectRequest.class)))
                .thenThrow(S3Exception.builder().statusCode(statusCode).build());

        assertThatThrownBy(() -> verifier.verifyUploaded(source))
                .isInstanceOf(ContractStorageUnavailableException.class);
    }

    @Test
    void keepsClientTransportFailuresRetryable() {
        when(s3Client.headObject(any(HeadObjectRequest.class))).thenThrow(SdkClientException.create("offline"));

        assertThatThrownBy(() -> verifier.verifyUploaded(source))
                .isInstanceOf(ContractStorageUnavailableException.class);
    }

    @Test
    void commitStillReadsTheSubmittedVersionInsteadOfTheLatestObject() {
        when(s3Client.headObject(any(HeadObjectRequest.class)))
                .thenReturn(validObject().build());

        verifier.verifyAll(job(), Map.of("source", "uploaded-version"));

        ArgumentCaptor<HeadObjectRequest> request = ArgumentCaptor.forClass(HeadObjectRequest.class);
        verify(s3Client).headObject(request.capture());
        assertThat(request.getValue().versionId()).isEqualTo("uploaded-version");
        assertThat(request.getValue().checksumMode()).isEqualTo(ChecksumMode.ENABLED);
        verifyNoMoreInteractions(s3Client);
    }

    @Test
    void commitRejectsADifferentReturnedVersionEvenWhenMetadataMatches() {
        when(s3Client.headObject(any(HeadObjectRequest.class)))
                .thenReturn(validObject().versionId("different-version").build());

        assertInvalidUpload(() -> verifier.verifyAll(job(), Map.of("source", "uploaded-version")));
    }

    private static Stream<HeadObjectResponse> invalidObjectMetadata() {
        return Stream.of(
                validObject().checksumSHA256("different").build(),
                validObject().checksumSHA256(null).build(),
                validObject().contentType("image/png").build(),
                validObject().contentLength(124L).build(),
                validObject().contentLength(null).build(),
                validObject().serverSideEncryption(ServerSideEncryption.AES256).build(),
                validObject().ssekmsKeyId("other-key").build());
    }

    private static HeadObjectResponse.Builder validObject() {
        return HeadObjectResponse.builder()
                .versionId("uploaded-version")
                .checksumSHA256(CHECKSUM)
                .contentType("image/jpeg")
                .contentLength(123L)
                .serverSideEncryption(ServerSideEncryption.AWS_KMS)
                .ssekmsKeyId(KMS_KEY);
    }

    private ContractJobSnapshot job() {
        ContractDocumentSnapshot document = new ContractDocumentSnapshot(
                "document", 0, null, null, null, null, null, null, List.of(source), NOW, NOW);
        return new ContractJobSnapshot(
                "job",
                1L,
                11L,
                ExternalContractJobStatus.UPLOADING,
                List.of(document),
                NOW,
                NOW,
                NOW.plusSeconds(300),
                null,
                null);
    }

    private void assertInvalidUpload(org.assertj.core.api.ThrowableAssert.ThrowingCallable operation) {
        assertThatThrownBy(operation)
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.CONTRACT_OCR_UPLOAD_INVALID);
    }
}

package com.landy.core.rental.contract.infra.s3;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import software.amazon.awssdk.awscore.exception.AwsErrorDetails;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.PutObjectTaggingRequest;
import software.amazon.awssdk.services.s3.model.S3Exception;

import com.landy.core.fixture.ContractS3PropertiesFixture;
import com.landy.core.rental.contract.domain.entity.ContractArtifactReference;
import com.landy.usecases.rental.contract.application.ContractStorageUnavailableException;

@ExtendWith(MockitoExtension.class)
class ContractArtifactRetentionTaggerTest {

    @Mock
    private S3Client s3Client;

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"NoSuchKey", "NoSuchVersion"})
    void objectGoneErrorsAreTreatedAsSuccessfulDeletionRace(String errorCode) {
        given(s3Client.putObjectTagging(any(PutObjectTaggingRequest.class))).willThrow(s3Exception(errorCode));

        assertThatCode(() -> tagger().markStored(List.of(reference()))).doesNotThrowAnyException();
    }

    @Test
    void otherNotFoundErrorsArePropagatedAsStorageFailure() {
        S3Exception exception = s3Exception("NoSuchBucket");
        given(s3Client.putObjectTagging(any(PutObjectTaggingRequest.class))).willThrow(exception);

        assertThatThrownBy(() -> tagger().markStored(List.of(reference())))
                .isInstanceOf(ContractStorageUnavailableException.class)
                .hasCauseInstanceOf(S3Exception.class);
    }

    private ContractArtifactRetentionTagger tagger() {
        return new ContractArtifactRetentionTagger(s3Client, ContractS3PropertiesFixture.of("bucket", "kms-key"));
    }

    private ContractArtifactReference reference() {
        return new ContractArtifactReference("key", "version", "checksum");
    }

    private S3Exception s3Exception(String errorCode) {
        return (S3Exception) S3Exception.builder()
                .statusCode(404)
                .awsErrorDetails(AwsErrorDetails.builder().errorCode(errorCode).build())
                .build();
    }
}

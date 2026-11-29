package com.landy.contractocr.infra.s3;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import software.amazon.awssdk.awscore.exception.AwsErrorDetails;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.PutObjectTaggingRequest;
import software.amazon.awssdk.services.s3.model.S3Exception;
import software.amazon.awssdk.services.s3.model.Tag;
import software.amazon.awssdk.services.s3.model.Tagging;

import com.landy.contractocr.domain.entity.ContractOcrArtifactReference;
import com.landy.contractocr.global.exception.ContractDraftArtifactInvalidException;
import com.landy.contractocr.global.exception.ContractStorageUnavailableException;

/** 보존 태그 전환이 사용자 경로와 같이 중복을 빼고 사라진 객체를 성공으로 보며 그 밖의 오류를 저장소 장애로 알리는지 확인한다. */
class ContractOcrRetentionTaggerTest {

    private static final ContractOcrArtifactReference SOURCE = new ContractOcrArtifactReference("source", "v1", "a");
    private static final ContractOcrArtifactReference DRAFT = new ContractOcrArtifactReference("draft", "v2", "b");

    private final S3Client s3Client = mock(S3Client.class);
    private final ContractOcrRetentionTagger tagger =
            new ContractOcrRetentionTagger(ContractOcrS3Fixtures.clients(s3Client), ContractOcrS3Fixtures.properties());

    @Test
    @DisplayName("key·version이 같은 참조는 한 번만 version 지정으로 태그 전체를 retention=stored로 바꾼다")
    void tagsEachUniqueVersionOnce() {
        tagger.markStored(List.of(SOURCE, DRAFT, SOURCE));

        verify(s3Client).putObjectTagging(request(SOURCE));
        verify(s3Client).putObjectTagging(request(DRAFT));
        verify(s3Client, times(2)).putObjectTagging(any(PutObjectTaggingRequest.class));
    }

    @Test
    @DisplayName("사라진 객체는 성공으로 보고 그 밖의 S3 오류는 저장소 장애다")
    void goneObjectsSucceedAndOtherErrorsAreUnavailable() {
        when(s3Client.putObjectTagging(any(PutObjectTaggingRequest.class)))
                .thenThrow(s3Exception(404, "NoSuchVersion"))
                .thenThrow(s3Exception(404, "NoSuchBucket"));

        assertThatCode(() -> tagger.markStored(List.of(SOURCE))).doesNotThrowAnyException();
        assertThatThrownBy(() -> tagger.markStored(List.of(SOURCE)))
                .isInstanceOf(ContractStorageUnavailableException.class);
    }

    @Test
    @DisplayName("세 값 중 하나라도 빈 참조는 S3를 부르기 전에 schema 오류다")
    void incompleteReferenceIsSchemaInvalid() {
        assertThatThrownBy(() -> tagger.markStored(List.of(SOURCE, new ContractOcrArtifactReference("k", "v", " "))))
                .isInstanceOf(ContractDraftArtifactInvalidException.class);
        verifyNoInteractions(s3Client);
    }

    private static PutObjectTaggingRequest request(ContractOcrArtifactReference reference) {
        return PutObjectTaggingRequest.builder()
                .bucket(ContractOcrS3Fixtures.BUCKET)
                .key(reference.key())
                .versionId(reference.versionId())
                .tagging(Tagging.builder()
                        .tagSet(Tag.builder().key("retention").value("stored").build())
                        .build())
                .build();
    }

    private static S3Exception s3Exception(int status, String code) {
        return (S3Exception) S3Exception.builder()
                .statusCode(status)
                .awsErrorDetails(AwsErrorDetails.builder().errorCode(code).build())
                .build();
    }
}

package com.landy.core.rental.contract.domain.entity;

import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import com.landy.core.global.entity.BaseEntity;
import com.landy.core.rental.contract.domain.type.ContractSourceStatus;

/**
 * 업로드된 원본 이미지 1개를 나타내는 JPA entity다. S3 key, version, checksum을 보관한다.
 */
@Entity
@Table(name = "contract_sources")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ContractSource extends BaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "contract_ocr_source_id")
    private Long contractSourceId;

    @Column(name = "source_public_id", nullable = false)
    private UUID sourcePublicId;

    @Column(name = "document_public_id", nullable = false)
    private UUID documentPublicId;

    @Column(name = "job_public_id", nullable = false)
    private UUID jobPublicId;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "source_index", nullable = false)
    private Integer sourceIndex;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false)
    private ContractSourceStatus status;

    @Column(name = "object_key", nullable = false, length = 1024)
    private String objectKey;

    @Column(name = "object_version_id", length = 1024)
    private String objectVersionId;

    @Column(name = "checksum_sha256", nullable = false, length = 128)
    private String checksumSha256;

    @Column(name = "content_type", nullable = false, length = 100)
    private String contentType;

    @Column(name = "content_length", nullable = false)
    private Long contentLength;

    public static ContractSource awaitingUpload(
            UUID sourceId,
            UUID documentId,
            UUID jobId,
            Long userId,
            int sourceIndex,
            String contentType,
            long contentLength,
            String checksumSha256,
            String objectKey) {
        ContractSource source = new ContractSource();
        source.sourcePublicId = sourceId;
        source.documentPublicId = documentId;
        source.jobPublicId = jobId;
        source.userId = userId;
        source.sourceIndex = sourceIndex;
        source.status = ContractSourceStatus.AWAITING_UPLOAD;
        source.contentType = contentType;
        source.contentLength = contentLength;
        source.checksumSha256 = checksumSha256;
        source.objectKey = objectKey;
        return source;
    }

    public void commit(String versionId) {
        this.status = ContractSourceStatus.COMMITTED;
        this.objectVersionId = versionId;
    }
}

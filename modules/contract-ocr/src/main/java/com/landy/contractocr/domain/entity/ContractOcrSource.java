package com.landy.contractocr.domain.entity;

import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import org.hibernate.annotations.Immutable;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import com.landy.contractocr.domain.type.ContractOcrSourceStatus;
import com.landy.contractocr.global.entity.ContractOcrBaseEntity;

/**
 * 업로드된 계약서 원본 이미지 1개다. 업로드·검증·삭제는 사용자 경로(core)가 수행하고 contract-ocr와 관리자는 보존 참조·분석
 * 입력·원본 열람에 읽기만 한다.
 *
 * <p>같은 테이블을 매핑하는 엔티티들이 테스트 H2 스키마를 함께 만들므로 컬럼 정의는 core와 같게 둔다.
 */
@Entity(name = "ContractOcrSource")
@Table(name = "contract_sources")
@Immutable
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ContractOcrSource extends ContractOcrBaseEntity {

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
    private ContractOcrSourceStatus status;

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

    /** 보존 작업 참조로 쓸 원본 객체의 key·version·checksum이다. */
    public ContractOcrArtifactReference artifactReference() {
        return new ContractOcrArtifactReference(objectKey, objectVersionId, checksumSha256);
    }
}

package com.landy.contractocr.global.entity;

import java.time.LocalDateTime;
import java.util.Objects;

import jakarta.persistence.Column;
import jakarta.persistence.EntityListeners;
import jakarta.persistence.MappedSuperclass;

import lombok.Getter;

/**
 * contract-ocr 소유 엔티티의 생성·갱신·삭제 시각이다.
 *
 * <p>같은 테이블을 매핑하는 core·관리자 엔티티와 테스트 H2 스키마(create-drop)를 함께 만들고 운영은 스키마를 검증만 하므로
 * 컬럼 정의는 core {@code BaseEntity}와 글자까지 같게 둔다. 시각은 Spring Data auditing 대신
 * {@link ContractOcrAuditingEntityListener}가 contract-ocr Clock으로 채운다.
 */
@Getter
@MappedSuperclass
@EntityListeners(ContractOcrAuditingEntityListener.class)
public abstract class ContractOcrBaseEntity implements ContractOcrAuditable {

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    @Column(name = "deleted_at")
    private LocalDateTime deletedAt;

    public void markDeleted(LocalDateTime now) {
        this.deletedAt = Objects.requireNonNull(now, "now");
    }

    public boolean isDeleted() {
        return this.deletedAt != null;
    }

    /** 삭제를 포함한 유일 키를 재사용하는 엔티티가 명시적인 도메인 동작 안에서만 복원한다. */
    protected void restore() {
        this.deletedAt = null;
    }

    /** 생성 시각이 이미 있으면 유지하고, 갱신 시각은 저장 시각으로 둔다. */
    @Override
    public void auditPersist(LocalDateTime now) {
        if (this.createdAt == null) {
            this.createdAt = now;
        }
        this.updatedAt = now;
    }

    @Override
    public void auditUpdate(LocalDateTime now) {
        this.updatedAt = now;
    }
}

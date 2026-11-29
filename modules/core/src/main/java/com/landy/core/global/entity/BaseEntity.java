package com.landy.core.global.entity;

import java.time.LocalDateTime;
import java.util.Objects;

import jakarta.persistence.Column;
import jakarta.persistence.EntityListeners;
import jakarta.persistence.MappedSuperclass;

import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.annotation.LastModifiedDate;
import org.springframework.data.jpa.domain.support.AuditingEntityListener;

import lombok.Getter;

@Getter
@MappedSuperclass
@EntityListeners(AuditingEntityListener.class)
public abstract class BaseEntity {

    @CreatedDate
    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @LastModifiedDate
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
}

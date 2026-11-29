package com.landy.contractocr.domain.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import org.hibernate.annotations.ColumnDefault;
import org.hibernate.annotations.DynamicUpdate;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** 분석 개인정보 정리의 필요 여부를 OCR 테이블 조회 없이 확인하는 사용자별 중립 표식이다. */
@Entity(name = "ContractOcrAnalysisOwner")
@Table(name = "contract_analysis_owners")
@DynamicUpdate
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ContractOcrAnalysisOwner {

    @Id
    @Column(name = "user_id")
    private Long userId;

    @ColumnDefault("false")
    @Column(name = "has_optional_analysis", nullable = false)
    private boolean hasOptionalAnalysis;

    @ColumnDefault("false")
    @Column(name = "has_legacy_workflow", nullable = false)
    private boolean hasLegacyWorkflow;

    public static ContractOcrAnalysisOwner optionalAnalysis(Long userId) {
        ContractOcrAnalysisOwner owner = new ContractOcrAnalysisOwner();
        owner.userId = userId;
        owner.hasOptionalAnalysis = true;
        return owner;
    }

    public void markOptionalAnalysis() {
        hasOptionalAnalysis = true;
    }
}

package com.landy.core.rental.contract.domain.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import org.hibernate.annotations.ColumnDefault;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** 선택 분석과 이전 worker 이력을 가진 회원의 정리 대상 표식이다. 분석 payload는 보관하지 않는다. */
@Entity
@Table(name = "contract_analysis_owners")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ContractAnalysisOwner {

    @Id
    @Column(name = "user_id")
    private Long userId;

    @ColumnDefault("false")
    @Column(name = "has_optional_analysis", nullable = false)
    private boolean hasOptionalAnalysis;

    @ColumnDefault("false")
    @Column(name = "has_legacy_workflow", nullable = false)
    private boolean hasLegacyWorkflow;
}

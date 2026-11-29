package com.landy.core.rental.contract.domain.entity;

import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** 업무 문서 유무와 별개로 분석 개인정보 정리 대상을 보존하는 문서별 표식이다. */
@Entity
@Table(name = "contract_analysis_documents")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ContractAnalysisDocument {

    @Id
    @Column(name = "document_public_id")
    private UUID documentPublicId;

    @Column(name = "user_id", nullable = false, updatable = false)
    private Long userId;
}

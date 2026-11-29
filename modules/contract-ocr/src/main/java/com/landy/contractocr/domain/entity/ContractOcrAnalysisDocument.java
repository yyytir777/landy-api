package com.landy.contractocr.domain.entity;

import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** 업무 문서가 없어져도 분석 개인정보 정리 대상을 남기는 문서별 중립 표식이다. */
@Entity(name = "ContractOcrAnalysisDocument")
@Table(name = "contract_analysis_documents")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ContractOcrAnalysisDocument {

    @Id
    @Column(name = "document_public_id")
    private UUID documentPublicId;

    @Column(name = "user_id", nullable = false, updatable = false)
    private Long userId;

    public static ContractOcrAnalysisDocument of(UUID documentPublicId, Long userId) {
        ContractOcrAnalysisDocument document = new ContractOcrAnalysisDocument();
        document.documentPublicId = documentPublicId;
        document.userId = userId;
        return document;
    }
}

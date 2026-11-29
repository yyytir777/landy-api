package com.landy.contractocr.infra.persistence;

import java.util.UUID;

import org.springframework.data.repository.Repository;

import com.landy.contractocr.domain.entity.ContractOcrAnalysisDocument;

/** 문서 잠금 트랜잭션에서 분석 정리에 필요한 문서별 표식을 기록한다. */
public interface ContractOcrAnalysisDocumentRepository extends Repository<ContractOcrAnalysisDocument, UUID> {

    ContractOcrAnalysisDocument save(ContractOcrAnalysisDocument document);
}

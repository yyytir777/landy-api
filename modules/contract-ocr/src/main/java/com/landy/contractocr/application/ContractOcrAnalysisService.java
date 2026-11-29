package com.landy.contractocr.application;

import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Service;

import lombok.RequiredArgsConstructor;

import com.landy.contractocr.application.dto.ContractOcrAnalysisResponse;
import com.landy.contractocr.implementation.ContractOcrAnalysisAvailability;
import com.landy.contractocr.implementation.ContractOcrAnalysisManager;

/** 관리자 명시 요청의 분석 등록과 결과 조회를 조립한다. 요청 커밋 후 listener가 외부 분석을 수행한다. */
@Service
@RequiredArgsConstructor
public class ContractOcrAnalysisService {

    private final ContractOcrAnalysisManager contractOcrAnalysisManager;
    private final ContractOcrAnalysisAvailability contractOcrAnalysisAvailability;

    /** 선택 분석이 개방되어 있는지 확인한 뒤 관리자의 요청을 등록한다. 새 분석의 외부 실행은 등록 트랜잭션 커밋 후 이벤트 경로가 맡는다. */
    public ContractOcrAnalysisResponse requestAnalysis(Long adminUserId, UUID documentId) {
        contractOcrAnalysisAvailability.requireEnabled();
        return contractOcrAnalysisManager.prepare(adminUserId, documentId);
    }

    /** 관리자에게 문서의 가장 최근 선택 분석을 제공한다. 문서가 없으면 오류, 분석 이력만 없으면 빈 결과다. */
    public Optional<ContractOcrAnalysisResponse> findLatest(UUID documentId) {
        return contractOcrAnalysisManager.findLatest(documentId);
    }
}

package com.landy.contractocr.implementation;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

import com.landy.contractocr.global.config.ContractOcrClockConfig;
import com.landy.contractocr.infra.persistence.ContractOcrAnalysisRetentionRepository;

/**
 * 문서 반려·회원 탈퇴의 같은 트랜잭션에서 선택 분석의 결과·요청 payload를 비우고 삭제 표시한다. 삭제 시각은 contract-ocr
 * 감사 시각(KST)이다. 커밋 뒤 별도 처리로 넘기지 않아 삭제 연동의 유실을 막는다.
 */
@Component
@RequiredArgsConstructor
public class ContractOcrAnalysisRetention {

    private final ContractOcrAnalysisRetentionRepository contractOcrAnalysisRetentionRepository;

    @Qualifier(ContractOcrClockConfig.CONTRACT_OCR_CLOCK) private final Clock clock;

    /** 반려·삭제된 문서의 모든 분석 payload를 호출자의 트랜잭션에서 비운다. */
    public void eraseForDocument(UUID documentId) {
        contractOcrAnalysisRetentionRepository.eraseForDocument(documentId, LocalDateTime.now(clock));
    }

    /** 탈퇴자의 모든 분석 payload를 호출자의 트랜잭션에서 비운다. */
    public void eraseForUser(Long userId) {
        contractOcrAnalysisRetentionRepository.eraseForUser(userId, LocalDateTime.now(clock));
    }
}

package com.landy.contractocr.implementation;

import java.time.Duration;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import lombok.extern.slf4j.Slf4j;

import com.landy.contractocr.domain.entity.ContractOcrCapacityGate;
import com.landy.contractocr.global.exception.ContractOcrErrorCode;
import com.landy.contractocr.global.exception.ContractOcrRetryableException;
import com.landy.contractocr.infra.persistence.ContractOcrCapacityGateRepository;
import com.landy.contractocr.infra.persistence.ContractOcrDocumentRepository;

/**
 * 아직 결정되지 않은 제출 문서 수를 사용자 접수와 같은 DB 잠금 아래에서 전역 검수 한도로 제한한다.
 *
 * <p>사용자 접수와 같은 설정 키·잠금 행·집계 기준·지표·로그를 쓴다. 한도({@code contract-ocr.admission.max-active-documents})는
 * 공통 실행 설정이 소유하며 기본값을 두지 않는다. 키가 빠진 채 낮은 기본값으로 조용히 줄어들지 않도록 기동을 실패시킨다.
 */
@Component
@Slf4j
public class ContractOcrAdmissionChecker {

    private final ContractOcrCapacityGateRepository contractOcrCapacityGateRepository;
    private final ContractOcrDocumentRepository contractOcrDocumentRepository;
    private final ContractOcrMetrics contractOcrMetrics;
    private final boolean open;
    private final int maxActiveDocuments;
    private final Duration retryAfter;

    public ContractOcrAdmissionChecker(
            ContractOcrCapacityGateRepository contractOcrCapacityGateRepository,
            ContractOcrDocumentRepository contractOcrDocumentRepository,
            ContractOcrMetrics contractOcrMetrics,
            @Value("${contract-ocr.admission.open:true}") boolean open,
            @Value("${contract-ocr.admission.max-active-documents}") int maxActiveDocuments,
            @Value("${contract-ocr.admission.retry-after:30s}") Duration retryAfter) {
        this.contractOcrCapacityGateRepository = contractOcrCapacityGateRepository;
        this.contractOcrDocumentRepository = contractOcrDocumentRepository;
        this.contractOcrMetrics = contractOcrMetrics;
        this.open = open;
        this.maxActiveDocuments = maxActiveDocuments;
        this.retryAfter = retryAfter;
    }

    /** 미결정 제출 문서와 이번 추가분이 전역 검수 한도 안에 있는지 잠금 아래에서 확인한다. 기존 실패 문서의 재요청은 추가분 0으로 검사한다. */
    public void assertDocumentCapacity(int requestedDocuments) {
        assertOpen();
        // 사용자별 job 제한과 전역 document 제한이 동일한 잠금 순서를 사용한다.
        lockGate();
        if (contractOcrDocumentRepository.countCapacityConsumingDocuments() + requestedDocuments > maxActiveDocuments) {
            contractOcrMetrics.recordAdmissionRejection(
                    ContractOcrErrorCode.CONTRACT_OCR_GLOBAL_CONTRACT_CAPACITY_EXCEEDED);
            log.warn("[ContractAdmission] requestedDocuments={}, result=GLOBAL_CAPACITY", requestedDocuments);
            throw new ContractOcrRetryableException(
                    ContractOcrErrorCode.CONTRACT_OCR_GLOBAL_CONTRACT_CAPACITY_EXCEEDED, retryAfter);
        }
    }

    /** 사용자 접수와 같은 DB 잠금 순서를 쓰도록 공용 게이트를 잠근다. */
    private void lockGate() {
        contractOcrCapacityGateRepository
                .findForUpdate(ContractOcrCapacityGate.SINGLETON_ID)
                .orElseThrow(() -> new IllegalStateException("contract capacity gate가 없습니다."));
    }

    /** 운영자가 접수를 닫은 경우 정원 조회 전에 거절하고 재시도 안내와 거절 지표를 남긴다. */
    private void assertOpen() {
        if (!open) {
            contractOcrMetrics.recordAdmissionRejection(ContractOcrErrorCode.CONTRACT_OCR_ADMISSION_CLOSED);
            // 운영자가 의도적으로 닫아둔 상태에서의 거절이다. 전역 포화(GLOBAL_CAPACITY)와 달리 조치 대상이 아니다.
            log.info("[ContractAdmission] result=CLOSED");
            throw new ContractOcrRetryableException(ContractOcrErrorCode.CONTRACT_OCR_ADMISSION_CLOSED, retryAfter);
        }
    }
}

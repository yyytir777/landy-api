package com.landy.core.rental.contract.implementation;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneOffset;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import lombok.extern.slf4j.Slf4j;

import com.landy.core.rental.contract.domain.entity.ContractCapacityGate;
import com.landy.core.rental.contract.infra.persistence.ContractCapacityGateRepository;
import com.landy.core.rental.contract.infra.persistence.ContractDocumentRepository;
import com.landy.core.rental.contract.infra.persistence.ContractJobRepository;
import com.landy.usecases.global.exception.ErrorCode;
import com.landy.usecases.rental.contract.application.ContractAdmissionExceededException;

/**
 * 사용자별 업로드 수와 아직 결정되지 않은 제출 문서 수를 DB lock 아래에서 제한한다.
 */
@Component
@Slf4j
public class ContractAdmissionChecker {

    private final ContractCapacityGateRepository contractCapacityGateRepository;
    private final ContractJobRepository contractJobRepository;
    private final ContractDocumentRepository contractDocumentRepository;
    private final ContractMetrics contractMetrics;
    private final Clock clock;
    private final boolean open;
    private final int maxActiveJobsPerUser;
    private final int maxActiveDocuments;
    private final Duration retryAfter;

    public ContractAdmissionChecker(
            ContractCapacityGateRepository contractCapacityGateRepository,
            ContractJobRepository contractJobRepository,
            ContractDocumentRepository contractDocumentRepository,
            ContractMetrics contractMetrics,
            Clock clock,
            @Value("${contract-ocr.admission.open:true}") boolean open,
            @Value("${contract-ocr.admission.max-active-jobs-per-user:1}") int maxActiveJobsPerUser,
            @Value("${contract-ocr.admission.max-active-documents:10}") int maxActiveDocuments,
            @Value("${contract-ocr.admission.retry-after:30s}") Duration retryAfter) {
        this.contractCapacityGateRepository = contractCapacityGateRepository;
        this.contractJobRepository = contractJobRepository;
        this.contractDocumentRepository = contractDocumentRepository;
        this.contractMetrics = contractMetrics;
        this.clock = clock;
        this.open = open;
        this.maxActiveJobsPerUser = maxActiveJobsPerUser;
        this.maxActiveDocuments = maxActiveDocuments;
        this.retryAfter = retryAfter;
    }

    /** 접수 허용 여부와 사용자별 활성 업로드 한도를 검사한다. 생성과 같은 잠금 경계를 사용해 정원을 넘는 접수를 막는다. */
    public void assertCanCreate(Long userId) {
        assertOpen();
        // 조회와 생성을 같은 singleton lock으로 직렬화해 동시 요청의 정원 초과를 막는다.
        lockGate();
        LocalDateTime now = LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
        if (contractJobRepository.countActiveJobs(userId, now) >= maxActiveJobsPerUser) {
            contractMetrics.recordAdmissionRejection(ErrorCode.CONTRACT_OCR_ACTIVE_JOB_LIMIT_EXCEEDED);
            // 사용자별 한도에 걸린 정상 거절이다. 서버가 조치할 것이 없다.
            log.info("[ContractAdmission] userId={}, result=ACTIVE_JOB_LIMIT", userId);
            throw new ContractAdmissionExceededException(ErrorCode.CONTRACT_OCR_ACTIVE_JOB_LIMIT_EXCEEDED, retryAfter);
        }
    }

    /** 미결정 제출 문서와 이번 추가분이 전역 검수 한도 안에 있는지 잠금 아래에서 확인한다. 기존 실패 문서의 재요청은 추가분 0으로 검사한다. */
    public void assertDocumentCapacity(int requestedDocuments) {
        assertOpen();
        // 사용자별 job 제한과 전역 document 제한이 동일한 잠금 순서를 사용한다.
        lockGate();
        if (contractDocumentRepository.countCapacityConsumingDocuments() + requestedDocuments > maxActiveDocuments) {
            contractMetrics.recordAdmissionRejection(ErrorCode.CONTRACT_OCR_GLOBAL_CONTRACT_CAPACITY_EXCEEDED);
            log.warn("[ContractAdmission] requestedDocuments={}, result=GLOBAL_CAPACITY", requestedDocuments);
            throw new ContractAdmissionExceededException(
                    ErrorCode.CONTRACT_OCR_GLOBAL_CONTRACT_CAPACITY_EXCEEDED, retryAfter);
        }
    }

    /** 사용자별 생성 한도와 전역 제출 한도가 같은 DB 잠금 순서를 사용하도록 공용 게이트를 잠근다. */
    private void lockGate() {
        contractCapacityGateRepository
                .findForUpdate(ContractCapacityGate.SINGLETON_ID)
                .orElseThrow(() -> new IllegalStateException("contract capacity gate가 없습니다."));
    }

    /** 운영자가 접수를 닫은 경우 정원 조회 전에 거절하고 재시도 안내와 거절 지표를 남긴다. */
    private void assertOpen() {
        if (!open) {
            contractMetrics.recordAdmissionRejection(ErrorCode.CONTRACT_OCR_ADMISSION_CLOSED);
            // 운영자가 의도적으로 닫아둔 상태에서의 거절이다. 전역 포화(GLOBAL_CAPACITY)와 달리 조치 대상이 아니다.
            log.info("[ContractAdmission] result=CLOSED");
            throw new ContractAdmissionExceededException(ErrorCode.CONTRACT_OCR_ADMISSION_CLOSED, retryAfter);
        }
    }
}

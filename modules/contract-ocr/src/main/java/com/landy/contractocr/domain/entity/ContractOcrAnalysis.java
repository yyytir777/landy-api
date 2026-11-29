package com.landy.contractocr.domain.entity;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import com.landy.contractocr.domain.type.ContractOcrAnalysisState;
import com.landy.contractocr.global.entity.ContractOcrBaseEntity;

/** 관리자 요청 한 번의 OCR 제안값만 보관한다. 계약서나 임차인의 상태를 전이하지 않는다. */
@Entity
@Table(name = "contract_ocr_analyses")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ContractOcrAnalysis extends ContractOcrBaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "contract_ocr_analysis_id")
    private Long contractOcrAnalysisId;

    @Column(name = "analysis_public_id", nullable = false)
    private UUID analysisPublicId;

    @Column(name = "document_public_id", nullable = false)
    private UUID documentPublicId;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "requested_by", nullable = false)
    private Long requestedBy;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 32)
    private ContractOcrAnalysisState status;

    @Column(name = "requested_at", nullable = false)
    private Instant requestedAt;

    @Column(name = "deadline_at", nullable = false)
    private Instant deadlineAt;

    @Column(name = "completed_at")
    private Instant completedAt;

    @Column(name = "invocation_id", length = 128)
    private String invocationId;

    @Column(name = "source_payload_json", nullable = false, columnDefinition = "text")
    private String sourcePayloadJson;

    @Column(name = "result_json", columnDefinition = "text")
    private String resultJson;

    @Column(name = "failure_type", length = 100)
    private String failureType;

    public static ContractOcrAnalysis queued(
            UUID analysisId,
            UUID documentId,
            Long userId,
            Long requestedBy,
            String sourcePayloadJson,
            Instant now,
            Instant deadlineAt) {
        ContractOcrAnalysis analysis = new ContractOcrAnalysis();
        analysis.analysisPublicId = analysisId;
        analysis.documentPublicId = documentId;
        analysis.userId = userId;
        analysis.requestedBy = requestedBy;
        analysis.sourcePayloadJson = sourcePayloadJson;
        analysis.status = ContractOcrAnalysisState.QUEUED;
        analysis.requestedAt = now;
        analysis.deadlineAt = deadlineAt;
        return analysis;
    }

    /** scheduler 없이 조회·claim·재요청 시 같은 기준으로 시간 초과를 판정한다. */
    public ContractOcrAnalysisState effectiveStatus(Instant now) {
        if ((status == ContractOcrAnalysisState.QUEUED || status == ContractOcrAnalysisState.PROCESSING)
                && !deadlineAt.isAfter(now)) {
            return ContractOcrAnalysisState.TIMED_OUT;
        }
        return status;
    }

    public boolean isRunning(Instant now) {
        ContractOcrAnalysisState current = effectiveStatus(now);
        return current == ContractOcrAnalysisState.QUEUED || current == ContractOcrAnalysisState.PROCESSING;
    }

    /** 다른 Lambda invocation의 재전달은 유료 provider를 다시 호출하지 못하게 막는다. */
    public boolean claim(String invocation, Instant now) {
        if (invocation == null || invocation.isBlank() || !isRunning(now)) {
            return false;
        }
        if (invocationId != null) {
            return invocationId.equals(invocation);
        }
        invocationId = invocation;
        status = ContractOcrAnalysisState.PROCESSING;
        return true;
    }

    public boolean acceptsCallback(String invocation, Instant now) {
        return effectiveStatus(now) == ContractOcrAnalysisState.PROCESSING
                && invocationId != null
                && invocationId.equals(invocation);
    }

    public void complete(String invocation, String result, Instant now) {
        if (acceptsCallback(invocation, now)) {
            resultJson = Objects.requireNonNull(result);
            status = ContractOcrAnalysisState.SUCCEEDED;
            completedAt = now;
        }
    }

    public void fail(String invocation, String failure, Instant now) {
        if (acceptsCallback(invocation, now)) {
            status = ContractOcrAnalysisState.FAILED;
            failureType = failure;
            completedAt = now;
        }
    }

    /** invoke 응답이 유실돼도 이미 claim한 작업은 실패로 덮어쓰지 않는다. */
    public void failDispatch(Instant now) {
        if (status == ContractOcrAnalysisState.QUEUED && invocationId == null) {
            status = ContractOcrAnalysisState.FAILED;
            failureType = "DISPATCH_FAILED";
            completedAt = now;
        }
    }
}

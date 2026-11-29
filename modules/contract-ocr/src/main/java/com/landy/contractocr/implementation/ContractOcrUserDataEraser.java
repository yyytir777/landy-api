package com.landy.contractocr.implementation;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.contractocr.global.config.ContractOcrClockConfig;
import com.landy.contractocr.infra.s3.ContractOcrKeyFactory;

/**
 * 관리자가 수행하는 회원 탈퇴에서 계약서 데이터를 정리한다. 사용자 본인 탈퇴의 계약서 정리(core {@code ContractUserDataLifecycle},
 * 순서 5)와 선택 분석 정리({@code ContractAnalysisDataLifecycle}, 순서 90)를 같은 문장·같은 순서로 재현한다.
 *
 * <p>호출자는 회원 행을 잠근 같은 탈퇴 트랜잭션에서 {@link #eraseDocuments}를 다른 컨텍스트 정리보다 먼저, {@link #eraseAnalyses}를
 * 모든 컨텍스트 정리 뒤 마지막에 부른다. 문서 정리의 삭제 표시가 진행 중 callback과의 잠금 fence이기 때문이다.
 *
 * <p>모든 삭제 표시는 {@code deleted_at = updated_at = 감사 시각(KST)}이며, 문서·job은 버전도 올린다. 문서 경로 삭제는
 * contract-ocr storage outbox 적재기 하나로 적재해 탈퇴 뒤에도 파일 회수가 이어지게 한다. 탈퇴 트랜잭션에만 참여한다.
 */
@Component
@RequiredArgsConstructor
public class ContractOcrUserDataEraser {

    private final JdbcTemplate jdbcTemplate;
    private final ContractOcrStorageOutboxAppender contractOcrStorageOutboxAppender;
    private final ContractOcrKeyFactory contractOcrKeyFactory;
    private final ContractOcrAnalysisRetention contractOcrAnalysisRetention;

    @Qualifier(ContractOcrClockConfig.CONTRACT_OCR_CLOCK) private final Clock clock;

    /**
     * workflow를 먼저 삭제 표시해 진행 중 callback과 직렬화한 뒤 원본·보관 경로를 수집한다. 보존 작업을 끊고, 보관 행을 삭제 중으로
     * 바꾼 뒤 모든 문서 경로의 삭제를 적재한다.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void eraseDocuments(Long userId) {
        LocalDateTime deletedAt = LocalDateTime.now(clock);
        // attempt/document UPDATE가 진행 중 callback 트랜잭션과 잠금으로 직렬화되는 fence가 되어, 이후 수집은 callback이
        // 커밋한 새 STORING 보관 행과 보존 작업까지 보게 된다.
        softDeleteWorkflowRows(userId, deletedAt);

        Map<UUID, String> purgeTargets = new LinkedHashMap<>();
        List<PurgeTarget> storedDocuments = jdbcTemplate.query(
                """
                        SELECT document_public_id, s3_prefix
                        FROM contract_stored_documents
                        WHERE user_id = ? AND deleted_at IS NULL
                        """,
                (resultSet, rowNumber) -> new PurgeTarget(
                        resultSet.getObject("document_public_id", UUID.class), resultSet.getString("s3_prefix")),
                userId);
        storedDocuments.forEach(target -> purgeTargets.put(target.documentId(), target.prefix()));
        List<WorkflowDocument> workflowDocuments = jdbcTemplate.query(
                """
                        SELECT job_public_id, document_public_id
                        FROM contract_documents
                        WHERE user_id = ?
                        """,
                (resultSet, rowNumber) -> new WorkflowDocument(
                        resultSet.getObject("job_public_id", UUID.class),
                        resultSet.getObject("document_public_id", UUID.class)),
                userId);
        workflowDocuments.forEach(target -> {
            String documentPrefix = contractOcrKeyFactory.documentPrefix(
                    userId, target.jobId().toString(), target.documentId().toString());
            purgeTargets.putIfAbsent(target.documentId(), documentPrefix);
        });

        stopPendingWork(userId, deletedAt);
        jdbcTemplate.update("""
            UPDATE contract_stored_documents
            SET status = 'DELETING', updated_at = ?
            WHERE user_id = ? AND deleted_at IS NULL
            """, deletedAt, userId);
        purgeTargets.forEach(contractOcrStorageOutboxAppender::enqueuePurge);
    }

    /** 탈퇴자의 선택 분석 결과와 요청 정보를 비우고 삭제 표시한다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void eraseAnalyses(Long userId) {
        contractOcrAnalysisRetention.eraseForUser(userId);
    }

    /** 탈퇴자의 이전 분석·후속 등록·파일 승격 작업을 중단한다. 실제 파일 회수에 필요한 삭제 작업은 보존한다. */
    private void stopPendingWork(Long userId, LocalDateTime deletedAt) {
        if (hasLegacyWorkflow(userId)) {
            jdbcTemplate.update("""
            UPDATE contract_ocr_action_outbox
            SET deleted_at = ?, updated_at = ?
            WHERE deleted_at IS NULL
              AND document_public_id IN (
                  SELECT document_public_id FROM contract_documents WHERE user_id = ?
              )
            """, deletedAt, deletedAt, userId);
            jdbcTemplate.update("""
            UPDATE contract_ocr_outbox
            SET deleted_at = ?, updated_at = ?
            WHERE deleted_at IS NULL
              AND document_public_id IN (
                  SELECT document_public_id FROM contract_documents WHERE user_id = ?
              )
            """, deletedAt, deletedAt, userId);
        }
        // promotion은 중단하지만 S3 삭제를 끝내야 하므로 PURGE_PREFIX 작업은 보존한다.
        // purge 대상 수집과 대칭으로 workflow 문서·보관 문서 양쪽에서 문서 id를 모은다.
        jdbcTemplate.update("""
            UPDATE contract_storage_outbox
            SET deleted_at = ?, updated_at = ?
            WHERE deleted_at IS NULL
              AND operation_type = 'PROMOTE_ARTIFACTS'
              AND (document_public_id IN (
                      SELECT document_public_id FROM contract_documents WHERE user_id = ?
                  ) OR document_public_id IN (
                      SELECT document_public_id FROM contract_stored_documents WHERE user_id = ?
                  ))
            """, deletedAt, deletedAt, userId, userId);
    }

    /** 영수증·시도·원본·문서·job을 삭제 표시해 탈퇴 이후 기존 workflow가 다시 사용되지 않게 한다. */
    private void softDeleteWorkflowRows(Long userId, LocalDateTime deletedAt) {
        softDelete("contract_tenant_registration_receipts", userId, deletedAt);
        softDelete("contract_idempotency_receipts", userId, deletedAt);
        if (hasLegacyWorkflow(userId)) {
            softDelete("contract_ocr_attempts", userId, deletedAt);
        }
        softDelete("contract_sources", userId, deletedAt);
        softDeleteVersioned("contract_documents", userId, deletedAt);
        softDeleteVersioned("contract_uploads", userId, deletedAt);
    }

    private boolean hasLegacyWorkflow(Long userId) {
        return Boolean.TRUE.equals(jdbcTemplate.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM contract_analysis_owners
                WHERE user_id = ? AND has_legacy_workflow = TRUE)
                """, Boolean.class, userId));
    }

    /** 직접 소유한 workflow 행들을 같은 감사 시각으로 일괄 삭제 표시한다. 테이블명은 내부 호출에서 고정한다. */
    private void softDelete(String table, Long userId, LocalDateTime deletedAt) {
        jdbcTemplate.update(
                "UPDATE " + table + " SET deleted_at = ?, updated_at = ?" + " WHERE user_id = ? AND deleted_at IS NULL",
                deletedAt,
                deletedAt,
                userId);
    }

    /** 버전이 있는 문서와 작업을 삭제 표시하면서 버전도 증가시켜 이전 상태의 후속 쓰기를 차단한다. */
    private void softDeleteVersioned(String table, Long userId, LocalDateTime deletedAt) {
        jdbcTemplate.update(
                "UPDATE " + table + " SET deleted_at = ?, updated_at = ?, row_version = row_version + 1"
                        + " WHERE user_id = ? AND deleted_at IS NULL",
                deletedAt,
                deletedAt,
                userId);
    }

    private record PurgeTarget(UUID documentId, String prefix) {}

    private record WorkflowDocument(UUID jobId, UUID documentId) {}
}

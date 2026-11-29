package com.landy.core.rental.contract.implementation;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

import com.landy.core.global.account.UserDataLifecycle;
import com.landy.core.usage.domain.type.UsageFeature;
import com.landy.core.usage.implementation.UsageAllowanceManager;

@Component
@Order(5)
@RequiredArgsConstructor
public class ContractUserDataLifecycle implements UserDataLifecycle {

    private final JdbcTemplate jdbcTemplate;
    private final ContractStorageOutboxAppender contractStorageOutboxAppender;
    private final ContractDocumentKeyFactory keyFactory;
    private final UsageAllowanceManager usageAllowanceManager;
    private final Clock clock;

    /** 탈퇴 처리에서 계약서 데이터 정리 단계를 구분하는 컨텍스트 이름을 제공한다. */
    @Override
    public String context() {
        return "contract";
    }

    /** workflow를 먼저 삭제 표시해 진행 중 callback과 직렬화한 뒤 원본·보관 경로를 수집한다. 보존 작업을 끊고 삭제 outbox는 남겨 탈퇴 후에도 파일 회수를 이어간다. */
    @Override
    public void deleteForUser(Long userId) {
        LocalDateTime deletedAt = LocalDateTime.now(clock);
        releaseOpenReservations(userId);
        boolean hasLegacyWorkflow = jdbcTemplate.queryForObject("""
                SELECT EXISTS (
                    SELECT 1 FROM contract_analysis_owners WHERE user_id = ? AND has_legacy_workflow = TRUE
                )
                """, Boolean.class, userId);
        // attempt/document UPDATE가 in-flight callback 트랜잭션과 lock 직렬화되는 fence가 되어,
        // 이후 수집은 callback이 커밋한 새 STORING stored document와 PROMOTE outbox까지 보게 된다.
        softDeleteWorkflowRows(userId, deletedAt, hasLegacyWorkflow);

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
            String documentPrefix = keyFactory.documentPrefix(
                    userId, target.jobId().toString(), target.documentId().toString());
            purgeTargets.putIfAbsent(target.documentId(), documentPrefix);
        });

        stopPendingWork(userId, deletedAt, hasLegacyWorkflow);
        jdbcTemplate.update("""
            UPDATE contract_stored_documents
            SET status = 'DELETING', updated_at = ?
            WHERE user_id = ? AND deleted_at IS NULL
            """, deletedAt, userId);
        purgeTargets.forEach(contractStorageOutboxAppender::enqueuePurge);
    }

    /**
     * 검수 전 문서는 탈퇴로 등록될 수 없으므로 접수 때 예약한 무료 횟수를 돌려준다. 탈퇴 뒤에는 관리자 등록·반려가 삭제 표시된
     * 문서에 닿지 않아 여기서 끝내야 재가입 계정이 남은 횟수를 온전히 이어받는다. 관리자 대행 탈퇴도 같은 규칙을 복제한다.
     */
    private void releaseOpenReservations(Long userId) {
        for (String key : usageAllowanceManager.openReservationKeys(userId, UsageFeature.CONTRACT_REGISTRATION)) {
            usageAllowanceManager.settle(userId, UsageFeature.CONTRACT_REGISTRATION, key, false);
        }
    }

    /** 탈퇴자의 이전 분석·후속 등록·파일 승격 작업을 중단한다. 실제 파일 회수에 필요한 삭제 작업은 보존한다. */
    private void stopPendingWork(Long userId, LocalDateTime deletedAt, boolean hasLegacyWorkflow) {
        if (hasLegacyWorkflow) {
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

    /** 영수증·시도·원본·문서를 삭제 표시해 탈퇴 이후 기존 workflow가 다시 사용되지 않게 한다. */
    private void softDeleteWorkflowRows(Long userId, LocalDateTime deletedAt, boolean hasLegacyWorkflow) {
        softDelete("contract_tenant_registration_receipts", userId, deletedAt);
        softDelete("contract_idempotency_receipts", userId, deletedAt);
        if (hasLegacyWorkflow) {
            softDelete("contract_ocr_attempts", userId, deletedAt);
        }
        softDelete("contract_sources", userId, deletedAt);
        softDeleteVersioned("contract_documents", userId, deletedAt);
        softDeleteVersioned("contract_uploads", userId, deletedAt);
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

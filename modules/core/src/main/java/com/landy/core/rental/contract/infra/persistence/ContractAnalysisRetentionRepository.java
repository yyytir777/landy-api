package com.landy.core.rental.contract.infra.persistence;

import java.time.LocalDateTime;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

/** 분석 모듈의 엔티티 없이 계약서 삭제에 따른 개인정보만 정리한다. 분석 생성·조회·상태 전이는 담당하지 않는다. */
@Repository
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class ContractAnalysisRetentionRepository {

    private final JdbcTemplate jdbcTemplate;

    /** 탈퇴자의 분석 payload를 비우고 삭제 표시한다. 식별 이력은 늦은 callback의 흐름 판별을 위해 남긴다. */
    public void eraseForUser(Long userId, LocalDateTime deletedAt) {
        boolean hasAnalysis = jdbcTemplate.queryForObject("""
                SELECT EXISTS (
                    SELECT 1 FROM contract_analysis_owners WHERE user_id = ? AND has_optional_analysis = TRUE
                )
                """, Boolean.class, userId);
        if (hasAnalysis) {
            jdbcTemplate.update("""
                UPDATE contract_ocr_analyses
                SET result_json = NULL, source_payload_json = '{}', deleted_at = ?, updated_at = ?
                WHERE user_id = ? AND deleted_at IS NULL
                """, deletedAt, deletedAt, userId);
        }
        // 전체 계약서 정리 뒤 실행되는 단계다. 고아 분석도 위에서 지운 후 문서·회원 표식을 회수한다.
        jdbcTemplate.update("DELETE FROM contract_analysis_documents WHERE user_id = ?", userId);
        jdbcTemplate.update("DELETE FROM contract_analysis_owners WHERE user_id = ?", userId);
    }

    /** 삭제된 문서의 모든 분석 payload를 같은 트랜잭션에서 비운다. 이미 정리한 행의 최초 삭제 시각은 보존한다. */
    public void eraseForDocument(UUID documentId, LocalDateTime deletedAt) {
        boolean hasAnalysis = jdbcTemplate.queryForObject("""
                SELECT EXISTS (
                    SELECT 1 FROM contract_analysis_documents WHERE document_public_id = ?
                )
                """, Boolean.class, documentId);
        if (!hasAnalysis) {
            return;
        }
        jdbcTemplate.update("""
                UPDATE contract_ocr_analyses
                SET result_json = NULL, source_payload_json = '{}', deleted_at = ?, updated_at = ?
                WHERE document_public_id = ? AND deleted_at IS NULL
                """, deletedAt, deletedAt, documentId);
    }
}

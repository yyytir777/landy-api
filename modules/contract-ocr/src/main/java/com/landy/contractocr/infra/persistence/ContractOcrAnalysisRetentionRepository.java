package com.landy.contractocr.infra.persistence;

import java.time.LocalDateTime;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

/**
 * 계약서 삭제·탈퇴에 따른 선택 분석의 개인정보만 정리한다. 분석 생성·조회·상태 전이는 담당하지 않는다.
 *
 * <p>사용자 경로(core)도 같은 행을 같은 SQL로 정리하므로 문장을 core와 같게 둔다. 삭제·탈퇴와 함께 커밋·롤백되도록 호출자의
 * 트랜잭션에만 참여한다.
 */
@Repository
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class ContractOcrAnalysisRetentionRepository {

    private final JdbcTemplate jdbcTemplate;

    /** 탈퇴자의 분석 payload를 비우고 삭제 표시한다. 식별 이력은 늦은 callback의 흐름 판별을 위해 남긴다. */
    public void eraseForUser(Long userId, LocalDateTime deletedAt) {
        if (Boolean.TRUE.equals(jdbcTemplate.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM contract_analysis_owners
                WHERE user_id = ? AND has_optional_analysis = TRUE)
                """, Boolean.class, userId))) {
            jdbcTemplate.update("""
                    UPDATE contract_ocr_analyses
                    SET result_json = NULL, source_payload_json = '{}', deleted_at = ?, updated_at = ?
                    WHERE user_id = ? AND deleted_at IS NULL
                    """, deletedAt, deletedAt, userId);
        }
        jdbcTemplate.update("DELETE FROM contract_analysis_documents WHERE user_id = ?", userId);
        jdbcTemplate.update("DELETE FROM contract_analysis_owners WHERE user_id = ?", userId);
    }

    /** 삭제된 문서의 모든 분석 payload를 같은 트랜잭션에서 비운다. 이미 정리한 행의 최초 삭제 시각은 보존한다. */
    public void eraseForDocument(UUID documentId, LocalDateTime deletedAt) {
        if (!Boolean.TRUE.equals(jdbcTemplate.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM contract_analysis_documents WHERE document_public_id = ?)
                """, Boolean.class, documentId))) {
            return;
        }
        jdbcTemplate.update("""
                UPDATE contract_ocr_analyses
                SET result_json = NULL, source_payload_json = '{}', deleted_at = ?, updated_at = ?
                WHERE document_public_id = ? AND deleted_at IS NULL
                """, deletedAt, deletedAt, documentId);
    }
}

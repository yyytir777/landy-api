package com.landy.contractocr.implementation;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

/** 일반 업로드 표만 읽어 이전 worker 호환 테이블에 접근할 필요가 있는지 확인한다. */
@Component
@RequiredArgsConstructor
public class ContractOcrLegacyRecoveryEligibility {

    private final JdbcTemplate jdbcTemplate;

    public boolean hasPendingLegacyWork() {
        return Boolean.TRUE.equals(jdbcTemplate.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM contract_analysis_owners WHERE has_legacy_workflow = TRUE)
                OR EXISTS (SELECT 1 FROM contract_documents
                  WHERE deleted_at IS NULL AND decision_status = 'PENDING'
                    AND current_attempt_public_id IS NOT NULL)
                OR EXISTS (SELECT 1 FROM contract_storage_outbox
                  WHERE deleted_at IS NULL AND attempt_public_id IS NOT NULL
                    AND status IN ('PENDING', 'FAILED', 'PROCESSING'))
                """, Boolean.class));
    }
}

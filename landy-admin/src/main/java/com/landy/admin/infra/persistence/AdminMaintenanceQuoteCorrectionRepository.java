package com.landy.admin.infra.persistence;

import java.util.Optional;

import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Slice;
import org.springframework.data.repository.Repository;

import com.landy.admin.domain.entity.AdminMaintenanceQuoteCorrectionHistory;

/** 관리자 정정 이력의 기록·재시도 확인·열람이다. 소유자 탈퇴의 soft delete는 core 탈퇴 정리가 SQL로 수행한다. */
public interface AdminMaintenanceQuoteCorrectionRepository
        extends Repository<AdminMaintenanceQuoteCorrectionHistory, Long> {

    AdminMaintenanceQuoteCorrectionHistory save(AdminMaintenanceQuoteCorrectionHistory correction);

    /** 같은 정정의 재시도인지 확인하려고 해당 revision의 이력을 읽는다. */
    Optional<AdminMaintenanceQuoteCorrectionHistory> findByQuoteIdAndRevisionAndDeletedAtIsNull(
            Long quoteId, int revision);

    /** 삭제되지 않은 정정 이력을 최신 revision 순으로 조회한다. */
    Slice<AdminMaintenanceQuoteCorrectionHistory> findByQuoteIdAndDeletedAtIsNullOrderByRevisionDesc(
            Long quoteId, Pageable pageable);
}

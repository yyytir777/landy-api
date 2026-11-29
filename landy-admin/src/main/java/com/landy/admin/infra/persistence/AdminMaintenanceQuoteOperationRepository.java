package com.landy.admin.infra.persistence;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import com.landy.admin.domain.entity.AdminMaintenanceQuoteOperation;

/** 운영 기록과 관리자 목록·상세가 쓰는 견적 행 조회다. 견적 행 생성과 공개 조회는 사용자 경로가 담당한다. */
public interface AdminMaintenanceQuoteOperationRepository extends Repository<AdminMaintenanceQuoteOperation, Long> {

    /** 견적을 적재하지 않고 부모 요청 ID만 읽어 요청 행을 먼저 잠글 수 있게 한다. */
    @Query(
            "select q.requestId from AdminMaintenanceQuoteOperation q where q.quoteId = :quoteId and q.deletedAt is null")
    Optional<Long> findRequestIdForQuoteId(@Param("quoteId") Long quoteId);

    Optional<AdminMaintenanceQuoteOperation> findByQuoteIdAndDeletedAtIsNull(Long quoteId);

    List<AdminMaintenanceQuoteOperation> findByRequestIdAndDeletedAtIsNullOrderByQuoteIdAsc(Long requestId);

    /** 목록 한 페이지의 요청들에 속한 삭제되지 않은 견적을 한 번에 읽는다. */
    List<AdminMaintenanceQuoteOperation> findByRequestIdInAndDeletedAtIsNullOrderByQuoteIdAsc(
            Collection<Long> requestIds);
}

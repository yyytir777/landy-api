package com.landy.batch.maintenance.infra.batch.persistence;

import java.time.LocalDateTime;
import java.util.List;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import com.landy.core.maintenance.domain.entity.MaintenanceRequest;

/**
 * 정기 만료가 처리할 요청 ID를 읽는다. 대상 컬럼(status·closes_at·deleted_at)은 사용자 경로도 매핑하므로 core 요청 매핑을
 * 그대로 쓰고, 후보 조회만 배치가 소유한다. 조건은 idx_maintenance_requests_expiry의 술어와 맞춘다.
 */
public interface MaintenanceExpiryCandidateRepository extends Repository<MaintenanceRequest, Long> {

    @Query(
            "select r.requestId from MaintenanceRequest r where r.deletedAt is null and r.status in (com.landy.core.maintenance.domain.type.MaintenanceRequestStatus.SUBMITTED, com.landy.core.maintenance.domain.type.MaintenanceRequestStatus.COLLECTING) and r.closesAt <= :now and r.requestId > :afterId order by r.requestId")
    List<Long> findExpiredRequestIds(
            @Param("now") LocalDateTime now, @Param("afterId") long afterId, Pageable pageable);
}

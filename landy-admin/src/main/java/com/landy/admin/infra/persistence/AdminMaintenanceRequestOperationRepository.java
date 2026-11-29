package com.landy.admin.infra.persistence;

import java.util.Optional;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import com.landy.admin.domain.entity.AdminMaintenanceRequestOperation;

/** 운영 기록이 바꿀 요청 행의 잠금과 관리자 조회의 요청 행 적재다. 사용자 경로의 잠금과 같은 행·같은 잠금 수준으로 직렬화한다. */
public interface AdminMaintenanceRequestOperationRepository extends Repository<AdminMaintenanceRequestOperation, Long> {

    /** 삭제되지 않은 요청 행을 쓰기 잠금으로 읽는다. 잠금을 기다린 뒤의 최신 상태를 반환한다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from AdminMaintenanceRequestOperation r where r.requestId = :requestId and r.deletedAt is null")
    Optional<AdminMaintenanceRequestOperation> lockActiveRequest(@Param("requestId") Long requestId);

    /** 관리자 상세·사진 열람·정정 이력 열람이 잠금 없이 삭제되지 않은 요청을 읽는다. */
    Optional<AdminMaintenanceRequestOperation> findByRequestIdAndDeletedAtIsNull(Long requestId);
}

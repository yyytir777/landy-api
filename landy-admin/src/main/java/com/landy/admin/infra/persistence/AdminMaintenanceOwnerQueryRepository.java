package com.landy.admin.infra.persistence;

import org.springframework.data.repository.Repository;

import com.landy.admin.domain.entity.AdminUserAccount;

/**
 * 집수리 운영 조회·기록이 요청 소유자가 아직 탈퇴하지 않았는지 확인한다. users 행은 회원 영역의 매핑을 읽기만 하며, 탈퇴한
 * 소유자의 요청은 운영 목록·상세·기록 대상에서 제외한다.
 */
public interface AdminMaintenanceOwnerQueryRepository extends Repository<AdminUserAccount, Long> {

    boolean existsByUserIdAndDeletedAtIsNull(Long userId);
}

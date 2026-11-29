package com.landy.admin.infra.persistence;

import java.util.List;
import java.util.Optional;

import org.springframework.data.repository.Repository;

import com.landy.admin.domain.entity.AdminUsageReservation;
import com.landy.admin.domain.type.AdminUsageFeature;
import com.landy.admin.domain.type.AdminUsageReservationStatus;

/** 관리자 정산이 같은 사용자 행 잠금 아래 읽는 사용량 저장소다. */
public interface AdminUsageReservationRepository extends Repository<AdminUsageReservation, Long> {

    Optional<AdminUsageReservation> findByFeatureAndResourceKey(AdminUsageFeature feature, String resourceKey);

    /** 대행 탈퇴 정산이 아직 열린 예약을 업무별로 읽는다. 사용자 행 잠금 아래에서만 호출한다. */
    List<AdminUsageReservation> findAllByUserIdAndFeatureAndStatus(
            Long userId, AdminUsageFeature feature, AdminUsageReservationStatus status);
}

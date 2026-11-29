package com.landy.core.usage.infra.persistence;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

import com.landy.core.usage.domain.entity.UsageReservation;
import com.landy.core.usage.domain.type.UsageFeature;
import com.landy.core.usage.domain.type.UsageReservationStatus;

public interface UsageReservationRepository extends JpaRepository<UsageReservation, Long> {

    Optional<UsageReservation> findByFeatureAndResourceKey(UsageFeature feature, String resourceKey);

    /** 탈퇴 정산이 아직 열린 예약을 업무별로 읽는다. 사용자 행 잠금 아래에서만 호출한다. */
    List<UsageReservation> findAllByUserIdAndFeatureAndStatus(
            Long userId, UsageFeature feature, UsageReservationStatus status);
}

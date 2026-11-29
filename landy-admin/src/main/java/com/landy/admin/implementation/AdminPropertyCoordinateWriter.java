package com.landy.admin.implementation;

import java.time.Clock;
import java.time.LocalDateTime;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.landy.admin.global.config.AdminClockConfig;
import com.landy.admin.infra.persistence.AdminPropertyRepository;

/** 외부 조회가 끝난 뒤 좌표만 짧은 트랜잭션으로 저장하기 위해 별도 빈으로 둔다. */
@Component
public class AdminPropertyCoordinateWriter {
    private final AdminPropertyRepository adminPropertyRepository;
    private final Clock clock;

    public AdminPropertyCoordinateWriter(
            AdminPropertyRepository adminPropertyRepository, @Qualifier(AdminClockConfig.ADMIN_CLOCK) Clock clock) {
        this.adminPropertyRepository = adminPropertyRepository;
        this.clock = clock;
    }

    @Transactional
    public int record(Long propertyId, String address, double latitude, double longitude) {
        return adminPropertyRepository.updateCoordinatesIfAddressMatchesAndMissing(
                propertyId, address, latitude, longitude, LocalDateTime.now(clock));
    }
}

package com.landy.admin.implementation;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

import com.landy.admin.domain.entity.AdminManagementContactProperty;
import com.landy.admin.global.config.AdminClockConfig;
import com.landy.admin.infra.persistence.AdminManagementContactPropertyRepository;

/** 관리자 건물 삭제에서도 개인 연락처는 보존하고 삭제 건물과의 연결만 해제한다. */
@Component
@RequiredArgsConstructor
public class AdminManagementContactPropertyCleaner {

    private final AdminManagementContactPropertyRepository adminManagementContactPropertyRepository;

    @Qualifier(AdminClockConfig.ADMIN_CLOCK) private final Clock clock;

    /** 호출자의 건물 행 잠금과 트랜잭션 안에서 활성 연결만 soft delete한다. */
    public void removeForProperty(Long propertyId) {
        LocalDateTime deletedAt = LocalDateTime.now(clock);
        List<AdminManagementContactProperty> links =
                adminManagementContactPropertyRepository.findAllByPropertyIdAndDeletedAtIsNull(propertyId);
        links.forEach(link -> link.markDeleted(deletedAt));
    }
}

package com.landy.core.rental.contact.implementation;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;

import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

import com.landy.core.rental.contact.domain.entity.ManagementContactProperty;
import com.landy.core.rental.contact.infra.persistence.ManagementContactPropertyRepository;

/** 건물을 삭제해도 사용자 주소록은 남기고 해당 건물과의 연결만 정리한다. */
@Component
@RequiredArgsConstructor
public class ManagementContactPropertyCleaner {

    private final ManagementContactPropertyRepository managementContactPropertyRepository;
    private final Clock clock;

    /** 호출자가 건물 행을 잠근 트랜잭션 안에서 활성 연결만 삭제 표시한다. */
    public void removeForProperty(Long propertyId) {
        LocalDateTime deletedAt = LocalDateTime.now(clock);
        List<ManagementContactProperty> links =
                managementContactPropertyRepository.findAllByPropertyIdAndDeletedAtIsNull(propertyId);
        links.forEach(link -> link.markDeleted(deletedAt));
    }
}

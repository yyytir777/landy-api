package com.landy.admin.implementation;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.admin.domain.entity.AdminProperty;
import com.landy.admin.global.exception.AdminErrorCode;
import com.landy.admin.global.exception.AdminException;
import com.landy.admin.infra.persistence.AdminPropertyRepository;

/**
 * 관리자 건물 이름·주소 수정이다. 활성 건물 행을 잠가 비동기 좌표 저장과 주소 변경을 직렬화한다.
 *
 * <p>바뀐 컬럼만 갱신하므로 같은 시점에 커밋된 삭제 표시를 수정이 되돌리지 않는다.
 */
@Component
@RequiredArgsConstructor
public class AdminPropertyUpdater {

    private final AdminPropertyRepository adminPropertyRepository;

    /** 활성 건물을 잠그고 수정하며 주소 변경·삭제 시 이전 좌표를 지운다. 없거나 삭제된 건물은 404다. */
    @Transactional
    public AdminProperty update(Long propertyId, String name, String address, boolean clearAddress) {
        AdminProperty property = adminPropertyRepository
                .findActiveByPropertyIdForUpdate(propertyId)
                .orElseThrow(() -> AdminException.of(AdminErrorCode.PROPERTY_NOT_FOUND));
        if (clearAddress) {
            property.replaceInfo(name, null);
        } else {
            property.update(name, address);
        }
        return property;
    }
}

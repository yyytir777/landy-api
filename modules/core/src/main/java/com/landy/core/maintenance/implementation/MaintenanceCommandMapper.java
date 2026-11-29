package com.landy.core.maintenance.implementation;

import com.landy.core.maintenance.domain.vo.MaintenanceDraftData;
import com.landy.usecases.maintenance.application.dto.MaintenanceDraftCommand;

/** 검증된 공개 입력을 저장·상태 전이가 사용하는 도메인 값으로 변환한다. */
public final class MaintenanceCommandMapper {

    private MaintenanceCommandMapper() {}

    /** 조회·잠금 전에 기존 도메인 값의 불변식을 다시 확인한다. */
    public static MaintenanceDraftData toDomain(MaintenanceDraftCommand command) {
        return new MaintenanceDraftData(
                command.propertyId(),
                command.addressSnapshot(),
                command.latitude(),
                command.longitude(),
                command.locationDetail(),
                MaintenanceContractMapper.toDomain(command.category()),
                command.description(),
                MaintenanceContractMapper.toDomain(command.preferredTiming()),
                command.draftVendorIds());
    }
}

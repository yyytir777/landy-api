package com.landy.core.fixture;

import com.landy.core.maintenance.domain.vo.MaintenanceDraftData;
import com.landy.core.maintenance.implementation.MaintenanceContractMapper;
import com.landy.usecases.maintenance.application.dto.MaintenanceDraftCommand;

/** 기존 도메인 시나리오 fixture를 공개 입력 계약으로 전달한다. */
public final class MaintenanceCommandFixtures {

    private MaintenanceCommandFixtures() {}

    public static MaintenanceDraftCommand draft(MaintenanceDraftData value) {
        return new MaintenanceDraftCommand(
                value.propertyId(),
                value.addressSnapshot(),
                value.latitude(),
                value.longitude(),
                value.locationDetail(),
                MaintenanceContractMapper.toContract(value.category()),
                value.description(),
                MaintenanceContractMapper.toContract(value.preferredTiming()),
                value.draftVendorIds());
    }
}

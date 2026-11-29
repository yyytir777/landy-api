package com.landy.core.maintenance.implementation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Arrays;
import java.util.List;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.json.JsonMapper;

import com.landy.core.maintenance.domain.vo.MaintenanceDraftData;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;
import com.landy.usecases.maintenance.application.dto.MaintenanceDraftCommand;

class MaintenanceContractBoundaryTest {

    @Test
    void publicEnumCodesKeepExistingJsonAndResponseConversion() throws ReflectiveOperationException {
        JsonMapper jsonMapper = new JsonMapper();
        for (String name : List.of(
                "MaintenanceCategory",
                "MaintenanceTiming",
                "MaintenanceCloseReason",
                "MaintenanceProcessingStatus",
                "MaintenanceRequestStatus",
                "MaintenanceQuoteStatus",
                "MaintenanceQuoteType")) {
            Class<?> contractType = contractType(name);
            Class<?> domainType = domainType(name);
            List<String> domainCodes = Arrays.stream(domainType.getEnumConstants())
                    .map(value -> ((Enum<?>) value).name())
                    .toList();
            List<String> contractCodes = Arrays.stream(contractType.getEnumConstants())
                    .map(value -> ((Enum<?>) value).name())
                    .toList();
            assertThat(contractCodes).containsExactlyElementsOf(domainCodes);
            assertThat(MaintenanceContractMapper.class
                            .getMethod("toContract", domainType)
                            .invoke(null, new Object[] {null}))
                    .isNull();
            for (Object domainValue : domainType.getEnumConstants()) {
                Object contractValue = MaintenanceContractMapper.class
                        .getMethod("toContract", domainType)
                        .invoke(null, domainValue);
                assertThat(((Enum<?>) contractValue).name()).isEqualTo(((Enum<?>) domainValue).name());
                assertThat(jsonMapper.writeValueAsString(contractValue))
                        .isEqualTo(jsonMapper.writeValueAsString(domainValue));
            }
        }
    }

    @Test
    void publicInputCodesRoundTripThroughDomainValues() throws ReflectiveOperationException {
        for (String name : List.of("MaintenanceCategory", "MaintenanceTiming")) {
            Class<?> contractType = contractType(name);
            Class<?> domainType = domainType(name);
            assertThat(MaintenanceContractMapper.class
                            .getMethod("toDomain", contractType)
                            .invoke(null, new Object[] {null}))
                    .isNull();
            for (Object contractValue : contractType.getEnumConstants()) {
                Object domainValue = MaintenanceContractMapper.class
                        .getMethod("toDomain", contractType)
                        .invoke(null, contractValue);
                Object restoredValue = MaintenanceContractMapper.class
                        .getMethod("toContract", domainType)
                        .invoke(null, domainValue);
                assertThat(restoredValue).isSameAs(contractValue);
            }
        }
    }

    @Test
    void draftValueValidationKeepsOptionalFieldsCoordinatePairsAndVendorRules() {
        for (List<Long> vendorIds : Arrays.asList(
                null,
                List.<Long>of(),
                List.of(2L, 1L),
                List.of(2L, 2L),
                List.of(0L),
                Arrays.asList(1L, null),
                List.of(1L, 2L, 3L, 4L, 5L, 6L))) {
            for (Double latitude : Arrays.asList(null, 37.0, 91.0, Double.NaN)) {
                Double longitude = latitude == null ? null : 127.0;
                assertSameValueContract(
                        () -> new MaintenanceDraftData(
                                null, null, latitude, longitude, null, null, null, null, vendorIds),
                        () -> MaintenanceCommandMapper.toDomain(new MaintenanceDraftCommand(
                                null, null, latitude, longitude, null, null, null, null, vendorIds)));
            }
        }
        assertSameValueContract(
                () -> new MaintenanceDraftData(null, null, 37.0, null, null, null, null, null, null),
                () -> MaintenanceCommandMapper.toDomain(
                        new MaintenanceDraftCommand(null, null, 37.0, null, null, null, null, null, null)));
    }

    private Class<?> contractType(String name) throws ClassNotFoundException {
        return Class.forName("com.landy.usecases.maintenance.application.type.External" + name);
    }

    private Class<?> domainType(String name) throws ClassNotFoundException {
        return Class.forName("com.landy.core.maintenance.domain.type." + name);
    }

    private void assertSameValueContract(Supplier<?> original, Supplier<?> converted) {
        Object originalValue;
        try {
            originalValue = original.get();
        } catch (BusinessException exception) {
            assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.MAINTENANCE_VALIDATION_FAILED);
            assertThatThrownBy(converted::get)
                    .isInstanceOfSatisfying(
                            BusinessException.class,
                            failure -> assertThat(failure.getErrorCode()).isEqualTo(exception.getErrorCode()));
            return;
        }
        assertThat(converted.get()).isEqualTo(originalValue);
    }
}

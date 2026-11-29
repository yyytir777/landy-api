package com.landy.core.rental.contract.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDate;
import java.util.HexFormat;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.json.JsonMapper;

import com.landy.core.rental.contract.implementation.ContractRequestHasher;
import com.landy.usecases.rental.contract.application.dto.ContractDraftValues;
import com.landy.usecases.rental.contract.application.dto.ContractTenantRegistrationCommand;
import com.landy.usecases.rental.tenant.application.type.ExternalBillingCycle;
import com.landy.usecases.rental.tenant.application.type.ExternalBillingTiming;
import com.landy.usecases.rental.tenant.application.type.ExternalContractType;

class ContractDraftValuesTest {

    @Test
    void legacyRequestPreservesReceiptHashAndInheritsStoredParking() {
        JsonMapper mapper = JsonMapper.builder().findAndAddModules().build();
        String legacyJson = """
                {"values":{"name":"김랜디","roomNumber":null,"phone":"010-1234-5678",
                "rentPrice":100000,"maintenanceFee":0,"depositAmount":0,"paymentDay":5,
                "billingTiming":"PREPAID","rentBillingCycle":"MONTHLY","startDate":"2026-09-01",
                "endDate":null},"notifyEnabled":true}
                """;
        var command = mapper.readValue(legacyJson, ContractTenantRegistrationCommand.class);
        var hasher = new ContractRequestHasher(mapper);
        assertThat(hasher.hashPayload(command)).isEqualTo(hasher.hashPayload(mapper.readTree(legacyJson)));

        var inherited = command.values().inheritMissingRegistrationFieldsFrom(parkingValues(true, "12가3456"));
        assertThat(inherited.resolvedContractType()).isEqualTo(ExternalContractType.PARKING);
        assertThat(inherited.resolvedParkingEnabled()).isTrue();
        assertThat(inherited.vehicleNumber()).isEqualTo("12가3456");
    }

    @Test
    void oneTimeRegistrationMatchesTheOriginalYearlyReceiptHashWithoutHidingAmountChanges() throws Exception {
        JsonMapper mapper = JsonMapper.builder().findAndAddModules().build();
        String legacyJson = """
                {"values":{"name":"YEARLY","roomNumber":"101","phone":"010-1234-5678",
                "rentPrice":8000000,"maintenanceFee":50000,"depositAmount":0,"paymentDay":5,
                "billingTiming":"PREPAID","rentBillingCycle":"YEARLY","startDate":"2026-03-20",
                "endDate":null},"notifyEnabled":true}
                """;
        String canonicalJson =
                legacyJson.replace("\"rentBillingCycle\":\"YEARLY\"", "\"rentBillingCycle\":\"ONE_TIME\"");
        ContractTenantRegistrationCommand command =
                mapper.readValue(canonicalJson, ContractTenantRegistrationCommand.class);
        String oldSerializedPayload = mapper.writeValueAsString(mapper.readTree(legacyJson));
        String originalReceiptHash = HexFormat.of()
                .formatHex(MessageDigest.getInstance("SHA-256")
                        .digest(oldSerializedPayload.getBytes(StandardCharsets.UTF_8)));
        ContractRequestHasher hasher = new ContractRequestHasher(mapper);

        assertThat(hasher.hashPayload(command)).isEqualTo(originalReceiptHash);
        assertThat(hasher.hashPayload(mapper.readValue(
                        canonicalJson.replace("\"rentPrice\":8000000", "\"rentPrice\":9000000"),
                        ContractTenantRegistrationCommand.class)))
                .isNotEqualTo(originalReceiptHash);
        assertThat(command.values().name()).isEqualTo("YEARLY");
        assertThat(command.values().endDate()).isNull();
    }

    @Test
    void explicitParkingWithoutVehicleClearsStoredNumberEvenWithMissingBillingFields() {
        var requested = new ContractDraftValues(
                "김랜디",
                null,
                "010-1234-5678",
                100000L,
                0L,
                0L,
                5,
                null,
                null,
                LocalDate.of(2026, 9, 1),
                null,
                ExternalContractType.PARKING,
                true,
                null);

        var inherited = requested.inheritMissingRegistrationFieldsFrom(parkingValues(true, "12가3456"));

        assertThat(inherited.vehicleNumber()).isNull();
        assertThat(inherited.resolvedParkingEnabled()).isTrue();
        assertThat(inherited.resolvedBillingTiming()).isEqualTo(ExternalBillingTiming.PREPAID);
    }

    @Test
    void parkingFieldsSurviveArtifactSerialization() {
        JsonMapper mapper = JsonMapper.builder().findAndAddModules().build();
        var values = parkingValues(true, "12가3456");
        assertThat(mapper.readValue(mapper.writeValueAsBytes(values), ContractDraftValues.class))
                .isEqualTo(values);
    }

    private ContractDraftValues parkingValues(Boolean enabled, String vehicle) {
        return new ContractDraftValues(
                "김랜디",
                null,
                "010-1234-5678",
                100000L,
                0L,
                0L,
                5,
                ExternalBillingTiming.PREPAID,
                ExternalBillingCycle.MONTHLY,
                LocalDate.of(2026, 9, 1),
                null,
                ExternalContractType.PARKING,
                enabled,
                vehicle);
    }
}

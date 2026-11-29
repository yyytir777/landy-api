package com.landy.admin.implementation;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Constructor;

import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import com.landy.admin.domain.entity.AdminUsageAllowance;
import com.landy.admin.domain.type.AdminUsageFeature;

class AdminUsageAllowancePolicyTest {
    @Test
    void settlingAnOldContractReservationReturnsOnlyThatCreditWithoutMonthlyGrant() throws Exception {
        Constructor<AdminUsageAllowance> constructor = AdminUsageAllowance.class.getDeclaredConstructor();
        constructor.setAccessible(true);
        AdminUsageAllowance allowance = constructor.newInstance();
        ReflectionTestUtils.setField(allowance, "contractRemaining", 1);
        ReflectionTestUtils.setField(allowance, "contractReserved", 2);
        allowance.settle(AdminUsageFeature.CONTRACT_REGISTRATION, false);
        assertThat(allowance.getContractRemaining()).isEqualTo(2);
        assertThat(allowance.getContractReserved()).isEqualTo(1);
        allowance.settle(AdminUsageFeature.CONTRACT_REGISTRATION, true);
        assertThat(allowance.getContractRemaining()).isEqualTo(2);
        assertThat(allowance.getContractReserved()).isZero();
    }
}

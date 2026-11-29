package com.landy.usecases.rental.contract.application.dto;

import java.time.LocalDate;

import com.landy.usecases.rental.tenant.application.type.ExternalBillingCycle;
import com.landy.usecases.rental.tenant.application.type.ExternalBillingTiming;

/** 기존 사용자·건물·호실·임차인 데이터로 기입 가능한 값만 받는다. 없는 선택 값은 빈칸을 유지한다. */
public record ContractPdfRequest(
        String templateVersion,
        String landlordPhone,
        String tenantName,
        String tenantPhone,
        String propertyAddress,
        String roomName,
        Long deposit,
        Long rentPrice,
        Long managementFee,
        Integer paymentDay,
        ExternalBillingCycle rentBillingCycle,
        ExternalBillingTiming billingTiming,
        LocalDate startDate,
        LocalDate endDate) {}

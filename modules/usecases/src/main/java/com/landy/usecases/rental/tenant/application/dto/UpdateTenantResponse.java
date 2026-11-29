package com.landy.usecases.rental.tenant.application.dto;

import java.time.LocalDate;

import com.landy.usecases.rental.tenant.application.type.ExternalBillingCycle;
import com.landy.usecases.rental.tenant.application.type.ExternalBillingTiming;
import com.landy.usecases.rental.tenant.application.type.ExternalContractType;

/** 수정 후 최신 편집값이다. billingPolicyEffectiveFromMonth가 이 청구 조건의 적용 시작 월이다. */
public record UpdateTenantResponse(
        Long tenantId,
        Long propertyId,
        Long roomId,
        String name,
        String roomNumber,
        String phone,
        Long rentPrice,
        Long maintenanceFee,
        Long depositAmount,
        Integer paymentDay,
        /**
         * 기존 수정 응답 DTO에 추가된 청구 시점이다. PREPAID는 귀속월 당월, POSTPAID는 귀속월 다음
         * 달에 paymentDay를 월말 보정해 dueDate를 계산한다.
         */
        ExternalBillingTiming billingTiming,
        /** 기존 수정 응답 DTO에 추가된 임대료 청구 주기다. ONE_TIME이면 rentPrice가 계약 총액이다. */
        ExternalBillingCycle rentBillingCycle,
        LocalDate startDate,
        LocalDate endDate,
        Boolean notifyEnabled,
        String billingPolicyEffectiveFromMonth,
        ExternalContractType contractType,
        Boolean parkingEnabled,
        String vehicleNumber,
        /** 세입자 본인에게 납부일 알림톡을 보낼지다. 임대인 푸시 설정인 notifyEnabled와 다른 축이다. */
        Boolean dueAlimtalkEnabled) {

    public static UpdateTenantResponse of(
            Long tenantId,
            Long propertyId,
            Long roomId,
            String name,
            String roomNumber,
            String phone,
            Long rentPrice,
            Long maintenanceFee,
            Long depositAmount,
            Integer paymentDay,
            ExternalBillingTiming billingTiming,
            ExternalBillingCycle rentBillingCycle,
            LocalDate startDate,
            LocalDate endDate,
            Boolean notifyEnabled,
            String billingPolicyEffectiveFromMonth,
            ExternalContractType contractType,
            Boolean parkingEnabled,
            String vehicleNumber,
            Boolean dueAlimtalkEnabled) {
        return new UpdateTenantResponse(
                tenantId,
                propertyId,
                roomId,
                name,
                roomNumber,
                phone,
                rentPrice,
                maintenanceFee,
                depositAmount,
                paymentDay,
                billingTiming,
                rentBillingCycle,
                startDate,
                endDate,
                notifyEnabled,
                billingPolicyEffectiveFromMonth,
                contractType,
                parkingEnabled,
                vehicleNumber,
                dueAlimtalkEnabled);
    }
}

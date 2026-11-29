package com.landy.usecases.rental.tenant.application.dto;

import java.time.LocalDate;

import com.landy.usecases.rental.tenant.application.type.ExternalBillingCycle;
import com.landy.usecases.rental.tenant.application.type.ExternalBillingTiming;
import com.landy.usecases.rental.tenant.application.type.ExternalContractType;

/**
 * 공개 API와 OCR 등록이 함께 사용하는 임차인 생성 application 계약이다.
 * 청구 시점은 호출부(요청 DTO·OCR draft)가 이미 확정해서 넘긴다.
 */
public record CreateTenantCommand(
        String name,
        String roomNumber,
        String phone,
        /** 회차당 임대료다. 월 주기면 월세, 기간 일시납이면 계약 총액이다. */
        Long rentPrice,
        Long maintenanceFee,
        Long depositAmount,
        Integer paymentDay,
        /**
         * PREPAID는 귀속월 당월, POSTPAID는 귀속월 다음 달에 paymentDay를 월말 보정해 dueDate를 계산한다.
         */
        ExternalBillingTiming billingTiming,
        /** 임대료 청구 주기다. ONE_TIME은 PREPAID만 허용한다. */
        ExternalBillingCycle rentBillingCycle,
        LocalDate startDate,
        LocalDate endDate,
        Boolean notifyEnabled,
        Long propertyId,
        ExternalContractType contractType,
        Boolean parkingEnabled,
        String vehicleNumber,
        /** 등록 시점에 세입자 납부일 알림톡을 켤지다. 생략하면 꺼짐이다. */
        Boolean dueAlimtalkEnabled,
        /** 사용자가 계약 기간 중복 안내를 확인하고 등록·수정을 허용했는지다. 생략하면 false다. */
        boolean allowContractOverlap) {
    /** 기간 중복 승인을 생략한 기존 호출은 중복을 거절한다. */
    public CreateTenantCommand(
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
            Long propertyId,
            ExternalContractType contractType,
            Boolean parkingEnabled,
            String vehicleNumber,
            Boolean dueAlimtalkEnabled) {
        this(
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
                propertyId,
                contractType,
                parkingEnabled,
                vehicleNumber,
                dueAlimtalkEnabled,
                false);
    }

    /** 알림톡 수신 설정을 받지 않는 계약서 등록이 사용하는 생성자다. 수신 설정은 생략값(꺼짐)으로 둔다. */
    public CreateTenantCommand(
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
            Long propertyId,
            ExternalContractType contractType,
            Boolean parkingEnabled,
            String vehicleNumber) {
        this(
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
                propertyId,
                contractType,
                parkingEnabled,
                vehicleNumber,
                null);
    }

    public CreateTenantCommand {
        contractType = contractType != null ? contractType : ExternalContractType.ROOM;
    }
}

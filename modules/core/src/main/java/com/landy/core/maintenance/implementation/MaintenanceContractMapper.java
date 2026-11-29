package com.landy.core.maintenance.implementation;

import com.landy.core.maintenance.domain.type.MaintenanceCategory;
import com.landy.core.maintenance.domain.type.MaintenanceCloseReason;
import com.landy.core.maintenance.domain.type.MaintenanceProcessingStatus;
import com.landy.core.maintenance.domain.type.MaintenanceQuoteStatus;
import com.landy.core.maintenance.domain.type.MaintenanceQuoteType;
import com.landy.core.maintenance.domain.type.MaintenanceRequestStatus;
import com.landy.core.maintenance.domain.type.MaintenanceTiming;
import com.landy.usecases.maintenance.application.type.ExternalMaintenanceCategory;
import com.landy.usecases.maintenance.application.type.ExternalMaintenanceCloseReason;
import com.landy.usecases.maintenance.application.type.ExternalMaintenanceProcessingStatus;
import com.landy.usecases.maintenance.application.type.ExternalMaintenanceQuoteStatus;
import com.landy.usecases.maintenance.application.type.ExternalMaintenanceQuoteType;
import com.landy.usecases.maintenance.application.type.ExternalMaintenanceRequestStatus;
import com.landy.usecases.maintenance.application.type.ExternalMaintenanceTiming;

/** 공개 계약 코드와 저장 도메인 코드를 분리하고, 선택 값의 null을 유지한다. */
public final class MaintenanceContractMapper {

    private MaintenanceContractMapper() {}

    /** 입력 계약을 도메인 값으로 변환한다. */
    public static MaintenanceCategory toDomain(ExternalMaintenanceCategory value) {
        if (value == null) return null;
        return switch (value) {
            case CLEANING -> MaintenanceCategory.CLEANING;
            case PLUMBING -> MaintenanceCategory.PLUMBING;
            case ELECTRICAL -> MaintenanceCategory.ELECTRICAL;
            case WALLPAPER_FLOORING -> MaintenanceCategory.WALLPAPER_FLOORING;
            case APPLIANCE -> MaintenanceCategory.APPLIANCE;
            case OTHER -> MaintenanceCategory.OTHER;
        };
    }

    public static ExternalMaintenanceCategory toContract(MaintenanceCategory value) {
        if (value == null) return null;
        return switch (value) {
            case CLEANING -> ExternalMaintenanceCategory.CLEANING;
            case PLUMBING -> ExternalMaintenanceCategory.PLUMBING;
            case ELECTRICAL -> ExternalMaintenanceCategory.ELECTRICAL;
            case WALLPAPER_FLOORING -> ExternalMaintenanceCategory.WALLPAPER_FLOORING;
            case APPLIANCE -> ExternalMaintenanceCategory.APPLIANCE;
            case OTHER -> ExternalMaintenanceCategory.OTHER;
        };
    }

    /** 입력 계약을 도메인 값으로 변환한다. */
    public static MaintenanceTiming toDomain(ExternalMaintenanceTiming value) {
        if (value == null) return null;
        return switch (value) {
            case ASAP -> MaintenanceTiming.ASAP;
            case THIS_WEEK -> MaintenanceTiming.THIS_WEEK;
            case NEXT_WEEK -> MaintenanceTiming.NEXT_WEEK;
            case FLEXIBLE -> MaintenanceTiming.FLEXIBLE;
        };
    }

    public static ExternalMaintenanceTiming toContract(MaintenanceTiming value) {
        if (value == null) return null;
        return switch (value) {
            case ASAP -> ExternalMaintenanceTiming.ASAP;
            case THIS_WEEK -> ExternalMaintenanceTiming.THIS_WEEK;
            case NEXT_WEEK -> ExternalMaintenanceTiming.NEXT_WEEK;
            case FLEXIBLE -> ExternalMaintenanceTiming.FLEXIBLE;
        };
    }

    public static ExternalMaintenanceCloseReason toContract(MaintenanceCloseReason value) {
        if (value == null) return null;
        return switch (value) {
            case MANUAL -> ExternalMaintenanceCloseReason.MANUAL;
            case DEADLINE -> ExternalMaintenanceCloseReason.DEADLINE;
            case REJECTED -> ExternalMaintenanceCloseReason.REJECTED;
        };
    }

    public static ExternalMaintenanceProcessingStatus toContract(MaintenanceProcessingStatus value) {
        if (value == null) return null;
        return switch (value) {
            case WAITING -> ExternalMaintenanceProcessingStatus.WAITING;
            case DELAYED -> ExternalMaintenanceProcessingStatus.DELAYED;
            case REJECTED -> ExternalMaintenanceProcessingStatus.REJECTED;
        };
    }

    public static ExternalMaintenanceRequestStatus toContract(MaintenanceRequestStatus value) {
        if (value == null) return null;
        return switch (value) {
            case DRAFT -> ExternalMaintenanceRequestStatus.DRAFT;
            case SUBMITTED -> ExternalMaintenanceRequestStatus.SUBMITTED;
            case COLLECTING -> ExternalMaintenanceRequestStatus.COLLECTING;
            case CLOSED -> ExternalMaintenanceRequestStatus.CLOSED;
        };
    }

    public static ExternalMaintenanceQuoteStatus toContract(MaintenanceQuoteStatus value) {
        if (value == null) return null;
        return switch (value) {
            case PENDING_DISPATCH -> ExternalMaintenanceQuoteStatus.PENDING_DISPATCH;
            case WAITING -> ExternalMaintenanceQuoteStatus.WAITING;
            case RECEIVED -> ExternalMaintenanceQuoteStatus.RECEIVED;
            case DECLINED -> ExternalMaintenanceQuoteStatus.DECLINED;
            case EXPIRED -> ExternalMaintenanceQuoteStatus.EXPIRED;
            case CLOSED -> ExternalMaintenanceQuoteStatus.CLOSED;
        };
    }

    public static ExternalMaintenanceQuoteType toContract(MaintenanceQuoteType value) {
        if (value == null) return null;
        return switch (value) {
            case RANGE -> ExternalMaintenanceQuoteType.RANGE;
            case SITE_VISIT_REQUIRED -> ExternalMaintenanceQuoteType.SITE_VISIT_REQUIRED;
        };
    }
}

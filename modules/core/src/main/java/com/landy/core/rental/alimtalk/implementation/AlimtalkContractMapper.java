package com.landy.core.rental.alimtalk.implementation;

import com.landy.core.rental.alimtalk.domain.type.AlimtalkBlockReason;
import com.landy.core.rental.alimtalk.domain.type.AlimtalkStatus;
import com.landy.core.rental.alimtalk.domain.type.AlimtalkType;
import com.landy.usecases.rental.alimtalk.application.type.ExternalAlimtalkBlockReason;
import com.landy.usecases.rental.alimtalk.application.type.ExternalAlimtalkStatus;
import com.landy.usecases.rental.alimtalk.application.type.ExternalAlimtalkType;

public final class AlimtalkContractMapper {

    private AlimtalkContractMapper() {}

    public static AlimtalkType toDomain(ExternalAlimtalkType value) {
        if (value == null) return null;
        return switch (value) {
            case DUE -> AlimtalkType.DUE;
            case OVERDUE -> AlimtalkType.OVERDUE;
        };
    }

    public static ExternalAlimtalkType toContract(AlimtalkType value) {
        if (value == null) return null;
        return switch (value) {
            case DUE -> ExternalAlimtalkType.DUE;
            case OVERDUE -> ExternalAlimtalkType.OVERDUE;
        };
    }

    public static AlimtalkStatus toDomain(ExternalAlimtalkStatus value) {
        if (value == null) return null;
        return switch (value) {
            case READY -> AlimtalkStatus.READY;
            case PENDING -> AlimtalkStatus.PENDING;
            case SENT -> AlimtalkStatus.SENT;
            case FAILED -> AlimtalkStatus.FAILED;
            case UNKNOWN -> AlimtalkStatus.UNKNOWN;
        };
    }

    public static ExternalAlimtalkStatus toContract(AlimtalkStatus value) {
        if (value == null) return null;
        return switch (value) {
            case READY -> ExternalAlimtalkStatus.READY;
            case PENDING -> ExternalAlimtalkStatus.PENDING;
            case SENT -> ExternalAlimtalkStatus.SENT;
            case FAILED -> ExternalAlimtalkStatus.FAILED;
            case UNKNOWN -> ExternalAlimtalkStatus.UNKNOWN;
        };
    }

    public static AlimtalkBlockReason toDomain(ExternalAlimtalkBlockReason value) {
        if (value == null) return null;
        return switch (value) {
            case NOT_DUE_TODAY -> AlimtalkBlockReason.NOT_DUE_TODAY;
            case NO_OUTSTANDING -> AlimtalkBlockReason.NO_OUTSTANDING;
            case NO_CHARGE -> AlimtalkBlockReason.NO_CHARGE;
            case ALREADY_SENT -> AlimtalkBlockReason.ALREADY_SENT;
            case PHONE_INVALID -> AlimtalkBlockReason.PHONE_INVALID;
            case DISPLAY_INVALID -> AlimtalkBlockReason.DISPLAY_INVALID;
            case USER_DISABLED -> AlimtalkBlockReason.USER_DISABLED;
            case UNAVAILABLE -> AlimtalkBlockReason.UNAVAILABLE;
        };
    }

    public static ExternalAlimtalkBlockReason toContract(AlimtalkBlockReason value) {
        if (value == null) return null;
        return switch (value) {
            case NOT_DUE_TODAY -> ExternalAlimtalkBlockReason.NOT_DUE_TODAY;
            case NO_OUTSTANDING -> ExternalAlimtalkBlockReason.NO_OUTSTANDING;
            case NO_CHARGE -> ExternalAlimtalkBlockReason.NO_CHARGE;
            case ALREADY_SENT -> ExternalAlimtalkBlockReason.ALREADY_SENT;
            case PHONE_INVALID -> ExternalAlimtalkBlockReason.PHONE_INVALID;
            case DISPLAY_INVALID -> ExternalAlimtalkBlockReason.DISPLAY_INVALID;
            case USER_DISABLED -> ExternalAlimtalkBlockReason.USER_DISABLED;
            case UNAVAILABLE -> ExternalAlimtalkBlockReason.UNAVAILABLE;
        };
    }
}

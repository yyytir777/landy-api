package com.landy.core.notification.implementation;

import com.landy.core.notification.domain.type.NotificationType;
import com.landy.core.notification.domain.type.Platform;
import com.landy.usecases.notification.application.type.ExternalNotificationType;
import com.landy.usecases.notification.application.type.ExternalPlatform;

/** 공개 계약과 도메인 enum 사이의 대응을 명시한다. 실제 변환이 필요한 방향만 둔다. */
public final class NotificationContractMapper {

    private NotificationContractMapper() {}

    /** Platform을 업무 처리용 도메인 값으로 변환하며 생략된 값은 유지한다. */
    public static Platform toDomain(ExternalPlatform value) {
        if (value == null) return null;
        return switch (value) {
            case ANDROID -> Platform.ANDROID;
            case IOS -> Platform.IOS;
        };
    }

    /** NotificationType을 공개 API 계약 값으로 변환하며 생략된 값은 유지한다. */
    public static ExternalNotificationType toContract(NotificationType value) {
        if (value == null) return null;
        return switch (value) {
            case DUE -> ExternalNotificationType.DUE;
            case OVERDUE -> ExternalNotificationType.OVERDUE;
            case CONTRACT_EXPIRING -> ExternalNotificationType.CONTRACT_EXPIRING;
            case CONTRACT_STARTING -> ExternalNotificationType.CONTRACT_STARTING;
            case CUSTOM -> ExternalNotificationType.CUSTOM;
            case PAYMENT_RECORDED -> ExternalNotificationType.PAYMENT_RECORDED;
            case CONTRACT_REGISTERED -> ExternalNotificationType.CONTRACT_REGISTERED;
            case CONTRACT_FAILED -> ExternalNotificationType.CONTRACT_FAILED;
        };
    }
}

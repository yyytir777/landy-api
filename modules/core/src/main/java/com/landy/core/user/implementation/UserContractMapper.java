package com.landy.core.user.implementation;

import com.landy.core.user.domain.type.OAuthProvider;
import com.landy.core.user.domain.type.UserStatus;
import com.landy.usecases.user.application.type.ExternalOAuthProvider;
import com.landy.usecases.user.application.type.ExternalUserStatus;

/** 공개 계약과 도메인 enum 사이의 대응을 명시한다. */
public final class UserContractMapper {

    private UserContractMapper() {}

    /** OAuthProvider을 업무 처리용 도메인 값으로 변환하며 생략된 값은 유지한다. */
    public static OAuthProvider toDomain(ExternalOAuthProvider value) {
        if (value == null) return null;
        return switch (value) {
            case KAKAO -> OAuthProvider.KAKAO;
            case GOOGLE -> OAuthProvider.GOOGLE;
            case APPLE -> OAuthProvider.APPLE;
        };
    }

    /** UserStatus을 공개 API 계약 값으로 변환하며 생략된 값은 유지한다. */
    public static ExternalUserStatus toContract(UserStatus value) {
        if (value == null) return null;
        return switch (value) {
            case DRAFT -> ExternalUserStatus.DRAFT;
            case VERIFIED -> ExternalUserStatus.VERIFIED;
            case ONBOARDED -> ExternalUserStatus.ONBOARDED;
        };
    }
}

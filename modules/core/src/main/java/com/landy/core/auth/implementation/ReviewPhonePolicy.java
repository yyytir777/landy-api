package com.landy.core.auth.implementation;

import java.util.regex.Pattern;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

/**
 * App Store 심사용 예약 전화번호에 적용하는 인증 예외를 판단한다.
 *
 * <p>심사자는 한국 휴대폰으로 SMS를 받을 수 없어 신규 가입(Sign in with Apple 포함)의 전화번호 인증을 마치지 못한다.
 * 고정 인증번호가 설정되면 예약 번호에는 SMS를 보내지 않고 그 인증번호로 인증한다. 심사마다 다른 계정이 같은 번호로
 * 가입을 마칠 수 있게 번호 중복 검사도 하지 않는다.
 *
 * <p>DB의 {@code users_phone_unique}는 예약 대역({@code 010-0000-XXXX})만 제외하므로(V70), 예약 번호는 이 대역
 * 안에서만 설정할 수 있고 벗어나면 기동을 막는다. 대역 밖 번호를 허용하면 중복 검사를 건너뛰어도 DB 제약에 걸린다.
 *
 * <p>고정 인증번호가 비어 있으면 예외를 적용하지 않는다. 예약 번호도 일반 번호처럼 SMS를 보내고 중복 검사를 받는다.
 */
@Component
public class ReviewPhonePolicy {

    private static final Pattern RESERVED_PHONE = Pattern.compile("^010-0000-\\d{4}$");
    private static final Pattern VERIFICATION_CODE = Pattern.compile("^\\d{6}$");

    private final String reviewPhone;
    private final String reviewCode;

    public ReviewPhonePolicy(
            @Value("${phone-verification.review-phone}") final String reviewPhone,
            @Value("${phone-verification.review-code}") final String reviewCode) {
        if (reviewPhone == null || !RESERVED_PHONE.matcher(reviewPhone).matches()) {
            throw new IllegalArgumentException(
                    "phone-verification.review-phone must be within the reserved 010-0000-XXXX block");
        }
        if (StringUtils.hasText(reviewCode)
                && !VERIFICATION_CODE.matcher(reviewCode).matches()) {
            throw new IllegalArgumentException("phone-verification.review-code must be 6 digits");
        }
        this.reviewPhone = reviewPhone;
        this.reviewCode = StringUtils.hasText(reviewCode) ? reviewCode : null;
    }

    /** 고정 인증번호가 설정돼 있고 예약 번호와 같을 때만 예외 대상이다. */
    public boolean isReviewPhone(String phone) {
        return reviewCode != null && reviewPhone.equals(phone);
    }

    /**
     * 실제로 발급되지 않아 심사·QA 계정만 함께 쓰는 예약 대역(010-0000-XXXX)인지 판단한다. 설정과 무관한 번호 규칙이라
     * 빈 없이 쓸 수 있으며, 같은 사람의 계정인지 판정할 때 이 대역은 제외한다.
     */
    public static boolean isReservedNumber(String phone) {
        return phone != null && RESERVED_PHONE.matcher(phone).matches();
    }

    /** 예약 번호에 저장할 고정 인증번호다. {@link #isReviewPhone}이 참인 번호에만 쓴다. */
    public String reviewCode() {
        if (reviewCode == null) {
            throw new IllegalStateException("phone-verification.review-code is not configured");
        }
        return reviewCode;
    }
}

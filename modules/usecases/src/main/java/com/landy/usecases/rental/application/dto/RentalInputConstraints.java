package com.landy.usecases.rental.application.dto;

/** 공개 임대 입력의 형식과 금액 상한이다. 도메인 불변식과의 일치는 계약 회귀 테스트로 검증한다. */
public final class RentalInputConstraints {

    public static final long MAX_AMOUNT = 100_000_000_000L;

    /** 임차인 연락처: 010 휴대전화 또는 지역번호·3/4자리 국번·4자리 가입자번호. 하이픈은 필수다. */
    public static final String TENANT_PHONE_PATTERN =
            "^(?:010-[0-9]{4}|(?:02|0(?:3[1-3]|4[1-4]|5[1-5]|6[1-4]))-[0-9]{3,4})-[0-9]{4}$";

    private RentalInputConstraints() {}
}

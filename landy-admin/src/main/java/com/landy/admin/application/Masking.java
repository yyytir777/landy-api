package com.landy.admin.application;

/** 관리자 응답에 원문을 노출하지 않는 등록 기기 토큰만 가린다. */
public final class Masking {

    private Masking() {}

    /** 앞 10자 + "..." (10자 미만이면 전체 + "...") */
    public static String token(String value) {
        if (value == null) return null;
        int keep = Math.min(10, value.length());
        return value.substring(0, keep) + "...";
    }
}

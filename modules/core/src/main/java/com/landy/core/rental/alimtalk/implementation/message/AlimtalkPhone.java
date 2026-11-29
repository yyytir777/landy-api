package com.landy.core.rental.alimtalk.implementation.message;

import java.util.regex.Pattern;

/**
 * 알림톡 수신 번호 규칙이다.
 *
 * <p>알림톡은 카카오 계정에 연결된 국내 휴대폰 번호로만 도달한다. 판정과 정규화가 갈라지면 미리보기에서는 보낼 수 있다고
 * 하고 실제 제출에서 거절되는 상태가 생기므로 한곳에 둔다.
 */
public final class AlimtalkPhone {

    private static final Pattern MOBILE = Pattern.compile("010\\d{8}");

    private AlimtalkPhone() {}

    /** 공급자가 요구하는 하이픈 없는 형태로 바꾼다. */
    public static String normalize(String phone) {
        return phone == null ? "" : phone.replace("-", "");
    }

    /** 표기 차이를 정규화한 전화번호가 알림톡 수신 대상으로 허용하는 휴대전화 형식인지 판단한다. */
    public static boolean isSendable(String phone) {
        return MOBILE.matcher(normalize(phone)).matches();
    }
}

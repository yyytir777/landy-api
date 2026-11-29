package com.landy.core.rental.alimtalk.domain.type;

/** 미리보기가 "지금은 보낼 수 없다"고 알려줄 때의 사유다. 임대인 화면이 그대로 문구로 쓰는 값이다. */
public enum AlimtalkBlockReason {

    /** 납부일 안내 대상이 아니다. 오늘이 어느 회차의 납부일도 아니다. */
    NOT_DUE_TODAY,
    /** 보낼 잔액이 없다. 납부일 안내는 이미 완납, 미납 안내는 미정산 회차가 없는 경우다. */
    NO_OUTSTANDING,
    /** 그 회차에 청구할 금액이 0원이다. */
    NO_CHARGE,
    /** 오늘 같은 회차를 이미 보냈거나 접수 결과가 불명확하다. */
    ALREADY_SENT,
    /** 수신 번호가 알림톡을 보낼 수 있는 형식이 아니다. */
    PHONE_INVALID,
    /** 이름·세대 표기가 템플릿 변수로 쓸 수 없는 값이다. */
    DISPLAY_INVALID,
    /** 임대인이 설정에서 이 계정의 알림톡을 꺼 뒀다. 설정 화면에서 스스로 켤 수 있다. */
    USER_DISABLED,
    /** 채널·템플릿 설정이 없어 발송 기능 자체가 꺼져 있다. */
    UNAVAILABLE
}

package com.landy.core.rental.alimtalk.domain.type;

/** 세입자에게 보내는 알림톡의 종류다. 승인된 카카오 템플릿 하나와 1:1로 대응한다. */
public enum AlimtalkType {

    /** 오늘이 납부일인 회차를 안내한다. 배치가 발송한다. */
    DUE,
    /** 납부일이 지났고 잔액이 남은 회차를 안내한다. 임대인이 직접 요청해야 발송한다. */
    OVERDUE
}

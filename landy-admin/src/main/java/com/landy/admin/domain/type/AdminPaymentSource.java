package com.landy.admin.domain.type;

/** {@code payments.payment_source} 저장값이다. 관리자가 적재한 초기 납부 이력을 사용자 경로가 같은 값으로 읽으므로 상수를 core와 같게 둔다. */
public enum AdminPaymentSource {
    MANUAL,
    BANK_AUTO,
    INITIALIZED
}

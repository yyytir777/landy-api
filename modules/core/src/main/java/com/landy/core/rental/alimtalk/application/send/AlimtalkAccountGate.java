package com.landy.core.rental.alimtalk.application.send;

/**
 * 임대인 계정 단위로 알림톡 발송이 허용되는지 묻는다.
 *
 * <p>계정 정보는 identity 컨텍스트가 소유하고 그쪽이 이미 rental을 참조하므로, rental이 반대로 계정 저장소를 직접
 * 읽으면 컨텍스트 간 순환이 생긴다. 그래서 rental이 필요한 질문만 인터페이스로 선언하고 구현을 identity에 둔다.
 */
public interface AlimtalkAccountGate {

    /** 계정이 차단됐거나 존재하지 않으면 false다. */
    boolean isSendingAllowed(Long userId);
}

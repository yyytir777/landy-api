package com.landy.core.rental.alimtalk.application.message;

import com.landy.core.rental.alimtalk.domain.type.AlimtalkBlockReason;

/**
 * 지금 보낼 수 있는지와, 보낼 수 있다면 무엇을 보낼지다.
 *
 * <p>보낼 수 없는 경우를 예외가 아니라 값으로 돌려준다. 미리보기가 "왜 못 보내는지"를 200으로 보여줘야 임대인이
 * 버튼을 누른 뒤에 실패를 만나지 않는다.
 */
public record AlimtalkResolution(AlimtalkMessage message, AlimtalkBlockReason blockReason) {

    public static AlimtalkResolution sendable(AlimtalkMessage message) {
        return new AlimtalkResolution(message, null);
    }

    public static AlimtalkResolution blocked(AlimtalkBlockReason blockReason) {
        return new AlimtalkResolution(null, blockReason);
    }

    public boolean isSendable() {
        return message != null;
    }
}

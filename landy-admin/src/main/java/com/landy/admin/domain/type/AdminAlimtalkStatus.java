package com.landy.admin.domain.type;

import java.util.List;

/**
 * 알림톡 한 건의 접수 상태다. {@code alimtalk_outbox.status} 저장값이며 상수와 판정을 core와 같게 둔다.
 *
 * <p>{@link #SENT}는 공급자가 접수했다는 뜻이며 세입자에게 최종 전달됐다는 뜻이 아니다. 최종 전달 결과는 이 서버에서
 * 확정하지 않는다.
 */
public enum AdminAlimtalkStatus {
    /** 발송하기로 적재했고 아직 공급자에 제출하지 않았다. 다시 보내도 안전한 유일한 상태다. */
    READY,
    /** 공급자에 제출했고 아직 결과를 받지 못했다. 접수됐을 수 있으므로 자동 재전송하지 않는다. */
    PENDING,
    /** 공급자 접수 확인. 최종 전달·읽음 성공을 뜻하지 않는다. */
    SENT,
    /** 공급자 거절·기한 경과·자격 소멸로 종료한 미발송이다. 같은 날짜의 재요청은 허용하지 않는다. */
    FAILED,
    /** 접수 여부가 불명확하다. 이중 발송·이중 과금을 막기 위해 자동 재전송하지 않는다. */
    UNKNOWN;

    /** 아직 끝나지 않은 시도다. 하루가 끝나면 남아 있으면 안 되는 상태들이기도 하다. */
    public static List<AdminAlimtalkStatus> unfinished() {
        return List.of(READY, PENDING);
    }

    /** 더 이상 바뀌지 않는 결과다. 운영자가 손으로 종결할 때도 이 상태로만 보낼 수 있다. */
    public boolean isTerminal() {
        return !unfinished().contains(this);
    }
}

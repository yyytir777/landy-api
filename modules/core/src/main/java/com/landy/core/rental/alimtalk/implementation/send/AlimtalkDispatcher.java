package com.landy.core.rental.alimtalk.implementation.send;

import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import com.landy.core.rental.alimtalk.application.message.AlimtalkMessage;
import com.landy.core.rental.alimtalk.application.send.AlimtalkDispatch;
import com.landy.core.rental.alimtalk.application.send.AlimtalkGateway;
import com.landy.core.rental.alimtalk.application.send.AlimtalkSubmission;
import com.landy.core.rental.alimtalk.implementation.AlimtalkRecorder;

/**
 * 저장된 알림톡 요청 하나를 공급자에 제출하고 결과를 기록한다.
 *
 * <p>즉시 발송(임대인 요청)과 납부일 배치가 같은 제출 경로를 쓴다. 두 경로가 각자 제출·기록을 구현하면 한쪽만 고쳐져
 * 결과 해석이 갈라진다.
 *
 * <p>외부 호출은 트랜잭션 밖에서 하고 결과 기록만 짧은 트랜잭션으로 감싼다. 제출은 한 번만 하며, 결과가 불명확하면
 * {@code UNKNOWN}으로 남기고 다시 보내지 않는다. 재전송은 유료 메시지의 이중 발송이자 이중 과금이다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AlimtalkDispatcher {

    private final AlimtalkGateway alimtalkGateway;
    private final AlimtalkRecorder alimtalkRecorder;

    /**
     * 제출 결과를 돌려준다. 호출자가 실패를 이유로 다시 호출하면 안 된다.
     *
     * <p>제출 직전에 시도를 {@code PENDING}으로 먼저 커밋한다. 그래야 여기서 프로세스가 죽었을 때 "제출하지 않은
     * 건(READY)"과 "제출했는데 결과를 모르는 건(PENDING)"이 구분된다. 후자는 재전송이 곧 이중 과금이다.
     *
     * <p>공급자 호출과 결과 기록의 실패는 성격이 다르다. 전자는 접수 여부를 모르는 것이라 {@code UNKNOWN}으로
     * 접어 기록까지 마치지만, 후자는 <b>결과를 아는데 기록만 못 한 것</b>이다. 그대로 성공을 돌려주면 호출자의
     * 집계는 접수됨인데 DB는 {@code PENDING}이라 둘이 갈라지므로, 아는 값을 error 로그에 남기고 예외를 올린다.
     * 그 로그가 수동 종결의 유일한 근거다. 여기서 잃으면 운영자가 공급자 콘솔을 직접 뒤져야 한다.
     */
    public AlimtalkSubmission dispatch(Long alimtalkOutboxEventId, AlimtalkMessage message) {
        if (!alimtalkRecorder.markSubmitted(alimtalkOutboxEventId, message.billingMonth(), message.amount())) {
            throw new IllegalStateException("READY 상태인 알림톡만 제출할 수 있습니다.");
        }

        AlimtalkSubmission submission;
        try {
            AlimtalkDispatch dispatch = message.toDispatch();
            submission = alimtalkGateway.submit(dispatch, String.valueOf(alimtalkOutboxEventId));
        } catch (RuntimeException exception) {
            log.warn("알림톡 접수 결과 불명: alimtalkOutboxEventId={}", alimtalkOutboxEventId, exception);
            submission = AlimtalkSubmission.unknown();
        }

        try {
            alimtalkRecorder.finish(alimtalkOutboxEventId, submission);
        } catch (RuntimeException exception) {
            // 이 행은 PENDING으로 남고 서버는 그 상태를 스스로 풀 수 없다. 운영자가 공급자 콘솔을 뒤지지 않고
            // 바로 수동 종결할 수 있도록 아는 값을 전부 남긴다. 개인정보는 없고 내부 식별자와 응답값뿐이다.
            log.error(
                    "알림톡 결과 기록 실패, 수동 종결 필요: alimtalkOutboxEventId={}, status={}, messageId={}, providerCode={}",
                    alimtalkOutboxEventId,
                    submission.status(),
                    submission.messageId(),
                    submission.providerCode(),
                    exception);
            throw exception;
        }
        return submission;
    }
}

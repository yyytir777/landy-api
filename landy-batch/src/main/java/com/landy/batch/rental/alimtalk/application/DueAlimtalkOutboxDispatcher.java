package com.landy.batch.rental.alimtalk.application;

import java.time.LocalDate;
import java.util.List;

import org.springframework.stereotype.Service;

import lombok.RequiredArgsConstructor;

import com.landy.batch.rental.alimtalk.application.dto.DueAlimtalkDispatchResult;
import com.landy.batch.rental.alimtalk.implementation.DueAlimtalkCandidateDispatcher;
import com.landy.batch.rental.alimtalk.implementation.DueAlimtalkOutboxReader;
import com.landy.core.rental.alimtalk.domain.entity.AlimtalkOutboxEvent;

/** 준비된 outbox를 순회하며 한 항목 실패를 격리하고 전체 발송 결과를 합산한다. */
@Service
@RequiredArgsConstructor
public class DueAlimtalkOutboxDispatcher {

    private final DueAlimtalkOutboxReader dueAlimtalkOutboxReader;
    private final DueAlimtalkCandidateDispatcher dueAlimtalkCandidateDispatcher;
    /**
     * 대상 날짜까지의 미제출 건을 모두 확인하고, 이번 실행의 제출·정리 실패를 돌려준다.
     *
     * <p>페이지 조회 자체가 실패하면 실행을 중단한다. 읽은 항목 하나의 오류는 식별자와 함께 보고하고 다음 항목을
     * 처리한다. 상태가 바뀌며 목록이 줄어들어도 페이지 offset을 사용하지 않아 누락되지 않는다.
     */
    public DueAlimtalkDispatchResult dispatchReadyUntilDrained(LocalDate targetDate, int size) {
        long lastProcessedOutboxId = 0;
        DueAlimtalkDispatchResult dispatchResult = DueAlimtalkDispatchResult.empty();
        while (true) {
            List<AlimtalkOutboxEvent> readyOutboxes =
                    dueAlimtalkOutboxReader.readAfter(targetDate, lastProcessedOutboxId, size);
            if (readyOutboxes.isEmpty()) {
                break;
            }
            for (AlimtalkOutboxEvent outbox : readyOutboxes) {
                lastProcessedOutboxId = outbox.getAlimtalkOutboxEventId();
                DueAlimtalkDispatchResult candidateResult = dueAlimtalkCandidateDispatcher.dispatch(outbox);
                dispatchResult = dispatchResult.plus(candidateResult);
            }
        }
        return dispatchResult;
    }
}

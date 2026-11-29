package com.landy.batch.global.logging;

import org.springframework.stereotype.Component;

import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import lombok.RequiredArgsConstructor;

/**
 * 예외를 삼켜 다음 실행을 보장하는 scheduler도 Spring의 scheduled-task 관측에는 실패로 남긴다.
 *
 * <p>로그는 각 scheduler가 실행 문맥과 함께 한 번만 남기고, 이 컴포넌트는 현재 observation의
 * error 상태만 바꾼다. 직접 호출된 테스트처럼 scheduled observation이 없는 경우에는 아무 일도 하지 않는다.
 */
@Component
@RequiredArgsConstructor
public class ScheduledFailureRecorder {

    private final ObservationRegistry observationRegistry;

    public void record(Throwable failure) {
        Observation current = observationRegistry.getCurrentObservation();
        if (current != null) {
            current.error(failure);
        }
    }
}

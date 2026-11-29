package com.landy.batch.global.infra.batch.schedule;

import java.util.List;

/**
 * 도메인 스케줄러가 자신의 trigger 실행 단위를 등록하는 창구다.
 *
 * <p>스케줄 시각은 공통 스케줄러가 DB에서 읽어 적용하고, 무엇을 실행할지는 도메인이 소유한다. 스케줄러 빈이
 * {@code @ConditionalOnProperty}로 꺼지면 해당 trigger도 등록되지 않는다.
 */
public interface BatchTriggerTaskProvider {

    List<BatchTriggerTask> batchTriggerTasks();
}

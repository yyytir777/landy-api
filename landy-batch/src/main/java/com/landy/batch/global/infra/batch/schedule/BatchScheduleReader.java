package com.landy.batch.global.infra.batch.schedule;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import com.landy.batch.global.domain.batch.BatchScheduleKey;
import com.landy.batch.global.infra.batch.persistence.BatchScheduleRepository;

/** 등록된 모든 trigger의 현재 스케줄을 읽는다. 행이 없는 정상 조회와 실패를 구분해 기존 예약을 보존하게 한다. */
@Slf4j
@Component
@RequiredArgsConstructor
public class BatchScheduleReader {

    private final BatchScheduleRepository scheduleRepository;

    public Optional<Map<BatchScheduleKey, BatchScheduleSnapshot>> readAll() {
        Map<BatchScheduleKey, BatchScheduleSnapshot> snapshots = new EnumMap<>(BatchScheduleKey.class);
        for (BatchScheduleKey key : BatchScheduleKey.values()) {
            snapshots.put(key, BatchScheduleSnapshot.fallback(key));
        }
        try {
            // 이 메서드에 트랜잭션을 열면 connection 획득 실패가 메서드 진입 전에 발생해 실패 표시를 반환하지 못한다.
            // 단일 조회이며 지연 연관관계도 없으므로 repository 호출 전체를 이 실패 경계 안에 둔다.
            scheduleRepository
                    .findAllByScheduleKeyInOrderByScheduleKeyAsc(List.of(BatchScheduleKey.values()))
                    .forEach(
                            schedule -> snapshots.put(schedule.getScheduleKey(), BatchScheduleSnapshot.from(schedule)));
        } catch (RuntimeException exception) {
            log.error("Batch 스케줄을 읽지 못했습니다. 기존 예약을 유지하며, 첫 기동에만 기본 스케줄을 사용합니다.", exception);
            return Optional.empty();
        }
        return Optional.of(snapshots);
    }
}

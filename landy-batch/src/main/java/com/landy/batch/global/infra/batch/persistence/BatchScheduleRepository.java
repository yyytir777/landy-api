package com.landy.batch.global.infra.batch.persistence;

import java.util.Collection;
import java.util.List;

import org.springframework.data.repository.Repository;

import com.landy.batch.global.domain.batch.BatchScheduleKey;

/** 배치 실행기가 예약에 쓰는 스케줄 행만 읽는다. 저장은 landy-admin의 관리자 매핑이 소유한다. */
public interface BatchScheduleRepository extends Repository<BatchSchedule, Long> {

    /**
     * 이 버전이 아는 키만 읽는다.
     *
     * <p>롤링 배포 중에는 새 버전이 먼저 마이그레이션을 적용하므로, 구버전 인스턴스가 자기 enum에 없는 키를 만난다.
     * 전체를 읽으면 그 한 행 때문에 조회가 통째로 실패해 새 예약 반영이 멈춘다. 모르는 키는 DB에서 걸러 낸다.
     */
    List<BatchSchedule> findAllByScheduleKeyInOrderByScheduleKeyAsc(Collection<BatchScheduleKey> scheduleKeys);
}

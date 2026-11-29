package com.landy.admin.infra.persistence;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

import org.springframework.data.repository.Repository;

import com.landy.admin.domain.entity.AdminBatchSchedule;
import com.landy.admin.domain.type.AdminBatchScheduleKey;

/** 관리자가 조회·변경하는 예약 행이다. 행을 만들거나 지우지 않으며 배치 실행기는 별도 매핑으로 같은 행을 읽기만 한다. */
public interface AdminBatchScheduleRepository extends Repository<AdminBatchSchedule, Long> {

    /**
     * 이 버전이 아는 키만 읽는다.
     *
     * <p>롤링 배포 중에는 새 버전이 먼저 마이그레이션을 적용하므로, 구버전 인스턴스가 자기 enum에 없는 키를 만난다.
     * 전체를 읽으면 그 한 행 때문에 조회가 통째로 실패해 어드민 목록이 깨진다. 모르는 키는 DB에서 걸러 낸다.
     */
    List<AdminBatchSchedule> findAllByScheduleKeyInOrderByScheduleKeyAsc(
            Collection<AdminBatchScheduleKey> scheduleKeys);

    Optional<AdminBatchSchedule> findByScheduleKey(AdminBatchScheduleKey scheduleKey);

    AdminBatchSchedule save(AdminBatchSchedule schedule);
}

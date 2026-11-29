package com.landy.admin.infra.persistence;

import java.time.LocalDate;
import java.util.List;

import org.springframework.data.repository.Repository;

import com.landy.admin.domain.entity.AdminExpenseException;

/** 정기 지출 종료가 종료일 이후의 회차 예외를 함께 지우기 위한 조회다. */
public interface AdminExpenseExceptionRepository extends Repository<AdminExpenseException, Long> {

    List<AdminExpenseException> findAllByRecurrenceRootIdAndScheduledDateGreaterThanEqualAndDeletedAtIsNull(
            Long recurrenceRootId, LocalDate scheduledDate);
}

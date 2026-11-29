package com.landy.core.rental.expense.infra.persistence;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import com.landy.core.rental.expense.domain.entity.ExpenseException;

public interface ExpenseExceptionRepository extends JpaRepository<ExpenseException, Long> {

    Optional<ExpenseException> findByRecurrenceRootIdAndScheduledDate(Long recurrenceRootId, LocalDate scheduledDate);

    @Query("""
            select e from ExpenseException e where e.recurrenceRootId in :ids and e.deletedAt is null
              and e.scheduledDate between :from and :to
            """)
    List<ExpenseException> findInRange(Collection<Long> ids, LocalDate from, LocalDate to);

    List<ExpenseException> findAllByRecurrenceRootIdAndScheduledDateGreaterThanEqualAndDeletedAtIsNull(
            Long recurrenceRootId, LocalDate scheduledDate);
}

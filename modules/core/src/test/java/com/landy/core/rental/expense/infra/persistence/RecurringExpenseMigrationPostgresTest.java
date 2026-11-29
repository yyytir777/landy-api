package com.landy.core.rental.expense.infra.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import org.flywaydb.core.Flyway;
import org.hibernate.SessionFactory;
import org.hibernate.cfg.Configuration;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.jpa.repository.support.JpaRepositoryFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.util.ReflectionTestUtils;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.landy.core.fixture.PostgresFlywayTestFixture;
import com.landy.core.fixture.SharedPostgres;
import com.landy.core.global.entity.BaseEntity;
import com.landy.core.rental.expense.domain.entity.Expense;
import com.landy.core.rental.expense.domain.entity.ExpenseException;
import com.landy.core.rental.expense.domain.type.ExpenseCategory;
import com.landy.core.rental.expense.domain.type.RecurrenceFrequency;

@Testcontainers(disabledWithoutDocker = true)
class RecurringExpenseMigrationPostgresTest {

    private static final SharedPostgres.Database POSTGRES = SharedPostgres.newDatabase();

    @Test
    void migrationPreservesManualExpensesAndEnforcesRulePeriodsAndExceptionIdentity() {
        flyway("59").migrate();
        JdbcTemplate jdbc = new JdbcTemplate(
                new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()));
        jdbc.update("""
                insert into expenses (user_id, property_id, amount, spent_at, category, created_at, updated_at)
                values (1, 1, 50000, '2026-09-12', 'UTILITIES', now(), now())
                """);
        Map<String, Object> manual = jdbc.queryForMap("select * from expenses");
        assertThat(flyway("60").migrate().migrationsExecuted).isOne();
        assertThat(flyway("60").validateWithResult().validationSuccessful).isTrue();
        assertThat(jdbc.queryForMap("select * from expenses where is_recurring=false"))
                .isEqualTo(manual);

        try (SessionFactory factory = sessionFactory()) {
            Expense root = rule(null, 1L, 1L, "2025-06-15", null);
            root.terminateRecurrence(LocalDate.of(2026, 4, 30));
            Expense stranger = rule(null, 2L, 2L, "2025-06-15", null);
            factory.inTransaction(session -> {
                session.persist(root);
                session.persist(stranger);
            });
            Long id = root.getExpenseId();
            Expense later = rule(id, 1L, 1L, "2025-11-15", null);
            ExpenseException override = ExpenseException.builder()
                    .recurrenceRootId(id)
                    .scheduledDate(LocalDate.of(2026, 2, 15))
                    .build();
            override.override(999L, ExpenseCategory.TAX, null);
            audit(override);

            factory.inTransaction(session -> {
                ExpenseRepository rules = new JpaRepositoryFactory(session).getRepository(ExpenseRepository.class);
                rules.findRootForUpdate(id).orElseThrow().endAt(LocalDate.of(2025, 11, 15), LocalDateTime.now());
                // IDENTITY INSERT 전 UPDATE를 보내야 즉시 배타 제약에 어긋나지 않는다.
                rules.flush();
                session.persist(later);
                session.persist(override);
            });
            factory.inTransaction(session -> {
                JpaRepositoryFactory repositories = new JpaRepositoryFactory(session);
                ExpenseRepository rules = repositories.getRepository(ExpenseRepository.class);
                ExpenseExceptionRepository exceptions = repositories.getRepository(ExpenseExceptionRepository.class);
                assertThat(rules.findOverlapping(1L, null, LocalDate.of(2026, 3, 1), LocalDate.of(2026, 3, 31)))
                        .singleElement()
                        .satisfies(rule -> assertThat(rule.getExpenseId()).isEqualTo(later.getExpenseId()));
                assertThat(rules.findOverlapping(1L, 2L, LocalDate.of(2026, 3, 1), LocalDate.of(2026, 3, 31)))
                        .isEmpty();
                assertThat(rules.findRootLocation(later.getExpenseId())).isEmpty();
                assertThat(rules.findRootLocation(id)).hasValueSatisfying(location -> {
                    assertThat(location.getUserId()).isEqualTo(1L);
                    assertThat(location.getPropertyId()).isEqualTo(1L);
                    assertThat(location.getRoomId()).isNull();
                });
                assertThat(rules.findSeriesIdsByLocation(1L, null)).containsExactly(id);
                assertThat(rules.findActiveSeries(id)).hasSize(2);
                assertThat(rules.findRootForUpdate(id).orElseThrow().getRecurrenceTerminatedOn())
                        .isEqualTo(LocalDate.of(2026, 4, 30));
                assertThat(rules.findSeriesEnds(List.of(id)))
                        .singleElement()
                        .satisfies(end -> assertThat(end.endDate()).isNull());
                assertThat(exceptions.findInRange(List.of(id), LocalDate.of(2026, 2, 1), LocalDate.of(2026, 2, 28)))
                        .singleElement()
                        .satisfies(value -> {
                            assertThat(value.getOverrideAmount()).isEqualTo(999L);
                            assertThat(value.getOverrideCategory()).isEqualTo(ExpenseCategory.TAX);
                        });
                assertThat(exceptions.findInRange(
                                List.of(stranger.getExpenseId()), LocalDate.of(2026, 2, 1), LocalDate.of(2026, 2, 28)))
                        .isEmpty();
                exceptions
                        .findByRecurrenceRootIdAndScheduledDate(id, override.getScheduledDate())
                        .orElseThrow()
                        .markDeleted(LocalDateTime.now());
                rules.findById(later.getExpenseId()).orElseThrow().endAt(LocalDate.of(2026, 4, 1), LocalDateTime.now());
            });
            // 같은 묶음의 인접 구간은 허용하고 겹치는 구간은 거절한다.
            factory.inTransaction(session -> session.persist(rule(id, 1L, 1L, "2026-04-01", "2026-05-01")));
            assertThatThrownBy(() -> insertRule(jdbc, id, "2026-03-15", "2026-04-15", false))
                    .isInstanceOf(DataIntegrityViolationException.class);
            insertRule(jdbc, id, "2026-03-15", "2026-04-15", true);
            assertThatThrownBy(() -> jdbc.update("""
                    insert into expense_exceptions (recurrence_root_id, scheduled_date, exception_type, created_at, updated_at)
                    values (?, '2026-02-15', 'SKIP', now(), now())
                    """, id)).isInstanceOf(DataIntegrityViolationException.class);
            // 삭제된 예외의 키를 재사용하며 새 ONCE나 예외 행을 만들지 않는다.
            factory.inTransaction(session -> {
                JpaRepositoryFactory repositories = new JpaRepositoryFactory(session);
                ExpenseRepository rules = repositories.getRepository(ExpenseRepository.class);
                ExpenseExceptionRepository exceptions = repositories.getRepository(ExpenseExceptionRepository.class);
                assertThat(rules.findSeriesEnds(List.of(id)))
                        .singleElement()
                        .satisfies(end -> assertThat(end.endDate()).isEqualTo(LocalDate.of(2026, 4, 30)));
                assertThat(exceptions.findInRange(
                                List.of(id), override.getScheduledDate(), override.getScheduledDate()))
                        .isEmpty();
                ExpenseException restored = exceptions
                        .findByRecurrenceRootIdAndScheduledDate(id, override.getScheduledDate())
                        .orElseThrow();
                restored.override(700L, ExpenseCategory.CLEANING, null);
                assertThat(restored.getExpenseExceptionId()).isEqualTo(override.getExpenseExceptionId());
            });
            assertThat(jdbc.queryForObject("select count(*) from expense_exceptions", Integer.class))
                    .isOne();
            assertThat(jdbc.queryForObject(
                            "select override_amount from expense_exceptions where deleted_at is null", Long.class))
                    .isEqualTo(700);
        }

        for (String update : List.of(
                "update expenses set recurrence_frequency='DAILY' where is_recurring=false",
                "update expenses set is_recurring=true where is_recurring=false",
                "update expenses set is_recurring=false where is_recurring=true",
                "update expenses set recurrence_frequency=null where is_recurring=true",
                "update expenses set recurrence_interval=null where is_recurring=true",
                "update expenses set spent_at=current_date where is_recurring=true",
                "update expenses set amount=0 where is_recurring=true",
                "update expenses set recurrence_interval=0 where is_recurring=true",
                "update expenses set recurrence_frequency='UNKNOWN' where is_recurring=true",
                "update expenses set category='UNKNOWN' where is_recurring=true",
                "update expenses set recurrence_effective_to=recurrence_effective_from where is_recurring=true",
                "update expenses set recurrence_anchor_date=recurrence_effective_from+1 where is_recurring=true",
                "update expenses set recurrence_root_id=expense_id where is_recurring=true",
                "update expenses set recurrence_terminated_on=current_date where is_recurring=false",
                "update expenses set recurrence_terminated_on=current_date where recurrence_root_id is not null",
                "update expense_exceptions set exception_type='SKIP'",
                "update expense_exceptions set override_amount=null",
                "update expense_exceptions set override_category='UNKNOWN'")) {
            assertThatThrownBy(() -> jdbc.update(update))
                    .as(update)
                    .isInstanceOf(DataIntegrityViolationException.class);
        }
        assertThat(jdbc.queryForObject("""
                select count(*) from information_schema.table_constraints
                where table_name in ('expenses', 'expense_exceptions') and constraint_type='FOREIGN KEY'
                """, Integer.class)).isZero();
        assertThat(jdbc.queryForMap("select * from expenses where is_recurring=false"))
                .isEqualTo(manual);
    }

    private void insertRule(JdbcTemplate jdbc, Long id, String from, String to, boolean deleted) {
        jdbc.update("""
                insert into expenses (is_recurring, recurrence_root_id, user_id, property_id, amount, category, recurrence_frequency,
                    recurrence_interval, recurrence_anchor_date, recurrence_effective_from, recurrence_effective_to, created_at, updated_at, deleted_at)
                values (true, ?, 1, 1, 100, 'UTILITIES', 'MONTHLY', 1, '2025-06-15', ?, ?, now(), now(), ?)
                """, id, LocalDate.parse(from), LocalDate.parse(to), deleted ? LocalDateTime.now() : null);
    }

    private Expense rule(Long root, Long user, Long property, String from, String to) {
        Expense rule = Expense.builder()
                .recurring(true)
                .recurrenceRootId(root)
                .userId(user)
                .propertyId(property)
                .amount(100L)
                .category(ExpenseCategory.UTILITIES)
                .recurrenceFrequency(RecurrenceFrequency.MONTHLY)
                .recurrenceInterval(1)
                .recurrenceAnchorDate(LocalDate.of(2025, 6, 15))
                .recurrenceEffectiveFrom(LocalDate.parse(from))
                .recurrenceEffectiveTo(to == null ? null : LocalDate.parse(to))
                .build();
        audit(rule);
        return rule;
    }

    private void audit(BaseEntity entity) {
        ReflectionTestUtils.setField(entity, "createdAt", LocalDateTime.of(2026, 9, 12, 9, 0));
        ReflectionTestUtils.setField(entity, "updatedAt", LocalDateTime.of(2026, 9, 12, 9, 0));
    }

    private SessionFactory sessionFactory() {
        return new Configuration()
                .addAnnotatedClass(Expense.class)
                .addAnnotatedClass(ExpenseException.class)
                .setProperty("hibernate.connection.url", POSTGRES.getJdbcUrl())
                .setProperty("hibernate.connection.username", POSTGRES.getUsername())
                .setProperty("hibernate.connection.password", POSTGRES.getPassword())
                .setProperty("hibernate.hbm2ddl.auto", "validate")
                .setProperty("hibernate.jpa_callbacks.enabled", "false")
                .buildSessionFactory();
    }

    private Flyway flyway(String target) {
        return PostgresFlywayTestFixture.configure()
                .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .locations("classpath:db/migration")
                .target(target)
                .load();
    }
}

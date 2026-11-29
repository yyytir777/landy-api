package com.landy.core.rental.expense.infra.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import java.time.LocalDateTime;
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
import com.landy.core.rental.expense.domain.entity.Expense;
import com.landy.core.rental.expense.domain.type.ExpenseCategory;
import com.landy.core.rental.payment.domain.entity.Payment;

@Testcontainers(disabledWithoutDocker = true)
class ExpenseMigrationPostgresTest {

    private static final SharedPostgres.Database POSTGRES = SharedPostgres.newDatabase();

    @Test
    void migrationPreservesPaymentsAndSupportsExpensePersistenceAndAggregation() {
        flyway("58").migrate();
        JdbcTemplate jdbc = new JdbcTemplate(
                new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()));
        jdbc.update("""
                insert into payments (user_id, tenant_id, billing_month, paid_at, amount,
                    rent_amount, maintenance_amount, payment_source, created_at, updated_at)
                values (1, 1, '2026-08-01', '2026-09-05', 500000, 500000, 0, 'MANUAL', now(), now())
                """);
        Map<String, Object> originalPayment = jdbc.queryForMap("select * from payments");

        assertThat(flyway("59").migrate().migrationsExecuted).isOne();
        assertThat(jdbc.queryForMap("select * from payments")).isEqualTo(originalPayment);
        assertThat(flyway("59").validateWithResult().validationSuccessful).isTrue();

        try (SessionFactory factory = sessionFactory()) {
            Expense first = expense(1L, 1L, 300000L);
            Expense second = expense(1L, 2L, 120000L);
            Expense deleted = expense(1L, 1L, 900000L);
            deleted.markDeleted(LocalDateTime.of(2026, 9, 12, 10, 0));
            Expense stranger = expense(2L, 3L, 800000L);
            factory.inTransaction(session -> {
                session.persist(first);
                session.persist(second);
                session.persist(deleted);
                session.persist(stranger);
            });
            factory.inTransaction(session -> {
                ExpenseRepository repository = new JpaRepositoryFactory(session).getRepository(ExpenseRepository.class);
                LocalDate from = LocalDate.of(2026, 9, 1);
                LocalDate to = LocalDate.of(2026, 9, 12);
                assertThat(repository.findDailyTotals(1L, null, null, from, to))
                        .singleElement()
                        .satisfies(total -> {
                            assertThat(total.getCategory()).isEqualTo(ExpenseCategory.REPAIR_MAINTENANCE);
                            assertThat(total.getSpentAt()).isEqualTo(to);
                            assertThat(total.getAmount()).isEqualTo(420000L);
                            assertThat(total.getCount()).isEqualTo(2L);
                        });
                assertThat(repository.findDailyTotals(1L, 1L, null, from, to))
                        .singleElement()
                        .satisfies(total -> assertThat(total.getAmount()).isEqualTo(300000L));
                assertThat(repository.findDailyTotals(1L, null, ExpenseCategory.OTHER, from, to))
                        .isEmpty();
                assertThat(repository.findDailyTotals(1L, 1L, ExpenseCategory.REPAIR_MAINTENANCE, to, to))
                        .singleElement()
                        .satisfies(total -> assertThat(total.getAmount()).isEqualTo(300000L));
                repository
                        .findActiveForUpdate(first.getExpenseId())
                        .orElseThrow()
                        .markDeleted(LocalDateTime.now());
            });
            assertThat(jdbc.queryForObject(
                            "select sum(amount) from expenses where user_id=1 and deleted_at is null", Long.class))
                    .isEqualTo(120000L);
        }

        assertThat(jdbc.update("update expenses set category='TAX'")).isEqualTo(4);
        assertThat(jdbc.queryForList("select distinct category from expenses", String.class))
                .containsExactly("TAX");
        assertThatThrownBy(() -> jdbc.update("update expenses set amount=0"))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("update expenses set category='UNKNOWN'"))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThat(jdbc.queryForObject("""
                select count(*) from information_schema.table_constraints
                where table_name='expenses' and constraint_type='FOREIGN KEY'
                """, Integer.class)).isZero();
    }

    private Expense expense(Long userId, Long propertyId, Long amount) {
        Expense expense = Expense.builder()
                .userId(userId)
                .propertyId(propertyId)
                .amount(amount)
                .spentAt(LocalDate.of(2026, 9, 12))
                .category(ExpenseCategory.REPAIR_MAINTENANCE)
                .title("수리비")
                .build();
        ReflectionTestUtils.setField(expense, "createdAt", LocalDateTime.of(2026, 9, 12, 9, 0));
        ReflectionTestUtils.setField(expense, "updatedAt", LocalDateTime.of(2026, 9, 12, 9, 0));
        return expense;
    }

    private SessionFactory sessionFactory() {
        return new Configuration()
                .addAnnotatedClass(Expense.class)
                .addAnnotatedClass(Payment.class)
                .setProperty("hibernate.connection.url", POSTGRES.getJdbcUrl())
                .setProperty("hibernate.connection.username", POSTGRES.getUsername())
                .setProperty("hibernate.connection.password", POSTGRES.getPassword())
                .setProperty("hibernate.hbm2ddl.auto", "validate")
                // Spring에 연결하지 않는 SessionFactory이므로 감사 시각을 직접 넣고 콜백을 끈다.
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

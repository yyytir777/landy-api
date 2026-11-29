package com.landy.core.rental.tenant.infra.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.List;

import org.hibernate.SessionFactory;
import org.hibernate.cfg.Configuration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.jpa.repository.support.JpaRepositoryFactory;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.landy.core.fixture.PaymentFixture;
import com.landy.core.fixture.PostgresFlywayTestFixture;
import com.landy.core.fixture.SharedPostgres;
import com.landy.core.fixture.TenantFixture;
import com.landy.core.rental.payment.domain.entity.Payment;
import com.landy.core.rental.tenant.domain.entity.Tenant;
import com.landy.core.rental.tenant.domain.entity.TenantBillingPolicy;
import com.landy.core.user.domain.entity.User;

/** 수익 요약이 쓰는 계약 조회 JPQL(findForRentalSummary)을 H2가 아닌 실제 PostgreSQL에서 실행해 삭제 계약의 포함 규칙을 잠근다. */
@Testcontainers(disabledWithoutDocker = true)
class RentalSummaryQueryPostgresTest {

    private static final SharedPostgres.Database POSTGRES = SharedPostgres.newDatabase();

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 9, 12, 9, 0);
    private static final LocalDate FROM = LocalDate.of(2026, 4, 1);
    private static final LocalDate TO = LocalDate.of(2026, 9, 30);

    /** 컨테이너 DB는 테스트 간에 공유되므로 조회 대상 호실을 분리하려고 호실 ID를 계속 증가시킨다. */
    private static long nextRoomId = 1L;

    @BeforeEach
    void migrate() {
        PostgresFlywayTestFixture.configure()
                .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .locations("classpath:db/migration")
                .load()
                .migrate();
    }

    @Test
    @DisplayName("활성 계약은 시작일이 범위 안이면, 삭제 계약은 범위 안에 본인 소유의 활성 납부가 있을 때만 포함한다")
    void findForRentalSummaryRestoresDeletedContractsOnlyThroughPreservedPayments() {
        try (SessionFactory factory = sessionFactory()) {
            Tenant active = tenant(11L, 1L, "2026-05-01", null, null);
            // 종료된 계약도 조회에는 포함되고, 청구 라인이 없어 집계 단계에서 빠진다.
            Tenant ended = tenant(11L, 1L, "2025-06-01", "2026-02-28", null);
            Tenant otherProperty = tenant(11L, 2L, "2026-05-01", null, null);
            Tenant notStarted = tenant(11L, 1L, "2026-10-01", null, null);
            Tenant deletedWithPayment = tenant(11L, 1L, "2026-05-01", null, NOW);
            Tenant deletedBeforeRange = tenant(11L, 1L, "2026-01-01", null, NOW);
            Tenant deletedWithRemovedPayment = tenant(11L, 1L, "2026-05-01", null, NOW);
            Tenant deletedWithoutPayment = tenant(11L, 1L, "2026-05-01", null, NOW);
            Tenant deletedWithForeignPayment = tenant(11L, 1L, "2026-05-01", null, NOW);
            Tenant stranger = tenant(12L, 1L, "2026-05-01", null, null);
            factory.inTransaction(session -> {
                for (Tenant tenant : List.of(
                        active,
                        ended,
                        otherProperty,
                        notStarted,
                        deletedWithPayment,
                        deletedBeforeRange,
                        deletedWithRemovedPayment,
                        deletedWithoutPayment,
                        deletedWithForeignPayment,
                        stranger)) {
                    session.persist(tenant);
                }
                session.persist(payment(11L, deletedWithPayment, "2026-08", null));
                session.persist(payment(11L, deletedBeforeRange, "2026-03", null));
                session.persist(payment(11L, deletedWithRemovedPayment, "2026-08", NOW));
                session.persist(payment(12L, deletedWithForeignPayment, "2026-08", null));
                session.persist(payment(12L, stranger, "2026-08", null));
            });

            factory.inTransaction(session -> {
                TenantRepository repository = new JpaRepositoryFactory(session).getRepository(TenantRepository.class);
                assertThat(repository.findForRentalSummary(11L, null, FROM, TO))
                        .extracting(Tenant::getTenantId)
                        .containsExactlyInAnyOrder(
                                active.getTenantId(),
                                ended.getTenantId(),
                                otherProperty.getTenantId(),
                                deletedWithPayment.getTenantId());
                assertThat(repository.findForRentalSummary(11L, 1L, FROM, TO))
                        .extracting(Tenant::getTenantId)
                        .containsExactlyInAnyOrder(
                                active.getTenantId(), ended.getTenantId(), deletedWithPayment.getTenantId());
                assertThat(repository.findForRentalSummary(11L, 2L, FROM, TO))
                        .extracting(Tenant::getTenantId)
                        .containsExactly(otherProperty.getTenantId());
            });
        }
    }

    private Tenant tenant(long userId, long propertyId, String startDate, String endDate, LocalDateTime deletedAt) {
        return TenantFixture.builder()
                .userId(userId)
                .propertyId(propertyId)
                .roomId(nextRoomId++)
                .startDate(LocalDate.parse(startDate))
                .endDate(endDate == null ? null : LocalDate.parse(endDate))
                .createdAt(NOW)
                .updatedAt(NOW)
                .deletedAt(deletedAt)
                .build();
    }

    private Payment payment(long userId, Tenant tenant, String billingMonth, LocalDateTime deletedAt) {
        YearMonth month = YearMonth.parse(billingMonth);
        return PaymentFixture.builder()
                .userId(userId)
                .tenantId(tenant.getTenantId())
                .billingMonth(month.atDay(1))
                .paidAt(month.atDay(5))
                .amount(100_000L)
                .createdAt(NOW)
                .updatedAt(NOW)
                .deletedAt(deletedAt)
                .build();
    }

    private SessionFactory sessionFactory() {
        return new Configuration()
                .addAnnotatedClass(User.class)
                .addAnnotatedClass(Tenant.class)
                .addAnnotatedClass(TenantBillingPolicy.class)
                .addAnnotatedClass(Payment.class)
                .setProperty("hibernate.connection.url", POSTGRES.getJdbcUrl())
                .setProperty("hibernate.connection.username", POSTGRES.getUsername())
                .setProperty("hibernate.connection.password", POSTGRES.getPassword())
                .setProperty("hibernate.hbm2ddl.auto", "validate")
                // Spring에 연결하지 않는 SessionFactory이므로 감사 시각을 직접 넣고 콜백을 끈다.
                .setProperty("hibernate.jpa_callbacks.enabled", "false")
                .buildSessionFactory();
    }
}

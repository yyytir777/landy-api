package com.landy.core.rental.alimtalk.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import javax.sql.DataSource;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.landy.core.fixture.SharedPostgres;
import com.landy.core.fixture.TenantFixture;
import com.landy.core.rental.alimtalk.application.send.AlimtalkGateway;
import com.landy.core.rental.tenant.domain.entity.Tenant;
import com.landy.core.rental.tenant.infra.persistence.TenantRepository;
import com.landy.core.support.CoreJpaTestConfiguration;
import com.landy.usecases.rental.alimtalk.application.dto.TenantDueAlimtalkBulkResponse;
import com.landy.usecases.rental.alimtalk.application.dto.TenantDueAlimtalkCommand;

@Testcontainers(disabledWithoutDocker = true)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@SpringBootTest(
        classes = CoreJpaTestConfiguration.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = {"spring.flyway.enabled=false", "spring.jpa.hibernate.ddl-auto=create-drop"})
@Import(TenantAlimtalkIntegrationConfiguration.class)
class DueAlimtalkSettingsPostgresConcurrencyTest {

    private static final SharedPostgres.Database POSTGRES = SharedPostgres.newDatabase();

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        properties.add("spring.datasource.username", POSTGRES::getUsername);
        properties.add("spring.datasource.password", POSTGRES::getPassword);
        properties.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
    }

    @MockitoBean
    private AlimtalkGateway alimtalkGateway;

    @Autowired
    private TenantAlimtalkService dueAlimtalkSettingsService;

    @Autowired
    private TenantRepository tenantRepository;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @BeforeEach
    void cleanUp() {
        tenantRepository.deleteAll();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    @DisplayName("일괄 알림톡 토글이 먼저 시작한 계약 금액 변경이나 삭제를 되돌리지 않는다")
    void bulkTogglePreservesConcurrentContractChanges(boolean deleted) throws Exception {
        Tenant tenant = tenantRepository.save(
                TenantFixture.builder().userId(1L).rentPrice(500_000L).build());
        try (Connection modifyingContract = dataSource.getConnection();
                ExecutorService executor = Executors.newSingleThreadExecutor()) {
            modifyingContract.setAutoCommit(false);
            String sql = deleted
                    ? "update tenants set rent_price = 700000, deleted_at = now() where tenant_id = ?"
                    : "update tenants set rent_price = 700000 where tenant_id = ?";
            try (PreparedStatement statement = modifyingContract.prepareStatement(sql)) {
                statement.setLong(1, tenant.getTenantId());
                statement.executeUpdate();
            }

            Future<TenantDueAlimtalkBulkResponse> toggle = executor.submit(
                    () -> dueAlimtalkSettingsService.updateAllDueAlimtalk(1L, new TenantDueAlimtalkCommand(true)));
            try {
                awaitTenantLockWait();
            } finally {
                modifyingContract.commit();
            }

            assertThat(toggle.get(5, TimeUnit.SECONDS).updatedCount()).isEqualTo(deleted ? 0 : 1);
        }

        Tenant current = tenantRepository.findById(tenant.getTenantId()).orElseThrow();
        assertThat(current.getRentPrice()).isEqualTo(700_000L);
        assertThat(current.isDeleted()).isEqualTo(deleted);
        assertThat(current.isDueAlimtalkEnabled()).isEqualTo(!deleted);
    }

    private void awaitTenantLockWait() throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        do {
            Boolean waiting = jdbcTemplate.queryForObject("""
                    select exists (
                        select 1 from pg_stat_activity
                        where datname = current_database() and pid <> pg_backend_pid()
                          and wait_event_type = 'Lock' and query like '%tenants%'
                    )
                    """, Boolean.class);
            if (Boolean.TRUE.equals(waiting)) {
                return;
            }
            TimeUnit.MILLISECONDS.sleep(20);
        } while (System.nanoTime() < deadline);
        throw new AssertionError("일괄 토글이 계약 변경 트랜잭션을 기다리지 않았습니다.");
    }
}

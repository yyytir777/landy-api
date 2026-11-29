package com.landy.admin.infra.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import javax.sql.DataSource;

import org.flywaydb.core.Flyway;
import org.hibernate.SessionFactory;
import org.hibernate.cfg.Configuration;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.repository.support.JpaRepositoryFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DelegatingDataSource;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.landy.admin.application.readmodel.AdminPaymentDuplicateKey;
import com.landy.admin.domain.entity.AdminExpense;
import com.landy.admin.domain.entity.AdminExpenseException;
import com.landy.admin.domain.entity.AdminPayment;
import com.landy.admin.domain.entity.AdminProperty;
import com.landy.admin.domain.entity.AdminRoom;
import com.landy.admin.domain.entity.AdminTenant;
import com.landy.admin.domain.entity.AdminTenantBillingPolicy;
import com.landy.admin.domain.type.AdminPaymentSource;
import com.landy.admin.fixture.AdminRentalFixture;
import com.landy.admin.fixture.AdminRentalFixture.TenantRow;
import com.landy.admin.fixture.AdminSharedPostgres;
import com.landy.admin.implementation.AdminPaymentDuplicateReader;
import com.landy.admin.implementation.AdminPaymentReader;
import com.landy.admin.implementation.AdminRoomNameReader;

/**
 * 관리자 임대 매핑이 Flyway로 만든 운영 스키마와 맞는지(validate), 관리자 납부 조회·중복 집계·호실 upsert·잠금 조회가 실제
 * PostgreSQL에서 사용자 경로와 같은 결과를 내는지, 제약 위반 분류가 운영 제약 이름을 찾는지 확인한다.
 */
@Testcontainers(disabledWithoutDocker = true)
class AdminRentalPersistencePostgresTest {

    private static final AdminSharedPostgres.Database POSTGRES = AdminSharedPostgres.newDatabase();

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 9, 29, 9, 0);
    private static final LocalDate AUGUST = LocalDate.of(2026, 8, 1);
    private static final LocalDate SEPTEMBER = LocalDate.of(2026, 9, 1);

    private JdbcClient jdbc;
    private static CountingDataSource dataSource;
    private static SessionFactory sessionFactory;

    @BeforeAll
    static void migrateSchema() {
        DataSource original =
                new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        // CREATE INDEX CONCURRENTLY 마이그레이션이 schema-history 트랜잭션의 자체 잠금을 기다리지 않게 한다.
        Flyway.configure()
                .configuration(Map.of("flyway.postgresql.transactional.lock", "false"))
                .dataSource(original)
                .locations("classpath:db/migration")
                .load()
                .migrate();
        dataSource = new CountingDataSource(original);
        sessionFactory = createSessionFactory();
    }

    @AfterAll
    static void closeSessionFactory() {
        if (sessionFactory != null) sessionFactory.close();
    }

    @BeforeEach
    void setup() {
        jdbc = JdbcClient.create(dataSource);
        for (String table : List.of("payments", "tenants", "rooms", "properties", "users")) {
            jdbc.sql("DELETE FROM " + table).update();
        }
        dataSource.statements.set(0);
    }

    @Test
    void paymentFiltersUseBillingMonthAndPreservePaginationAndSoftDeletion() {
        long august = payment(11L, 101L, AUGUST, "MANUAL", null);
        long september = payment(11L, 101L, SEPTEMBER, "MANUAL", null);
        payment(11L, 104L, SEPTEMBER, "BANK_AUTO", null);
        long otherTenant = payment(11L, 102L, SEPTEMBER, "MANUAL", null);
        payment(12L, 103L, SEPTEMBER, "MANUAL", null);
        payment(11L, 101L, SEPTEMBER, "MANUAL", NOW);

        sessionFactory.inTransaction(session -> {
            var repository = new JpaRepositoryFactory(session).getRepository(AdminPaymentRepository.class);
            var page = PageRequest.of(0, 1, Sort.by(Sort.Direction.DESC, "paymentId"));
            var ownerPayments =
                    repository.findAllBySearchFilter(11L, null, null, null, null, null, null, null, null, page);
            assertThat(ownerPayments.getTotalElements()).isEqualTo(4);
            assertThat(ownerPayments.getContent())
                    .extracting(AdminPayment::getPaymentId)
                    .containsExactly(otherTenant);

            var filtered = repository.findAllBySearchFilter(
                    11L,
                    101L,
                    null,
                    null,
                    AdminPaymentSource.MANUAL,
                    AUGUST,
                    SEPTEMBER,
                    null,
                    null,
                    PageRequest.of(0, 20));
            assertThat(filtered.getContent())
                    .extracting(AdminPayment::getPaymentId)
                    .containsExactlyInAnyOrder(august, september);
            // paidAt은 두 행 모두 10월이다. 청구월로 필터링하는 기존 계약을 유지한다.
            assertThat(repository.findAllBySearchFilter(
                            11L,
                            101L,
                            null,
                            null,
                            AdminPaymentSource.MANUAL,
                            SEPTEMBER,
                            SEPTEMBER,
                            null,
                            null,
                            PageRequest.of(0, 20)))
                    .extracting(AdminPayment::getPaymentId)
                    .containsExactly(september);
            assertThat(repository.findAllBySearchFilter(
                            11L,
                            101L,
                            null,
                            null,
                            AdminPaymentSource.MANUAL,
                            SEPTEMBER.plusMonths(1),
                            null,
                            null,
                            null,
                            PageRequest.of(0, 20)))
                    .isEmpty();
            AdminPayment detail =
                    repository.findByPaymentIdAndDeletedAtIsNull(august).orElseThrow();
            assertThat(detail.getRentAmount()).isEqualTo(100_000L);
            assertThat(detail.getMaintenanceAmount()).isZero();
            assertThat(detail.getPaymentSource()).isEqualTo(AdminPaymentSource.MANUAL);
        });
    }

    @Test
    void paymentCreationSortKeepsScopedCountAndTieDirectionAcrossEveryPage() {
        long late = sortedPayment(11, 7, LocalDate.of(2026, 9, 1), NOW.plusHours(2), null);
        long early = sortedPayment(11, 7, LocalDate.of(2026, 10, 1), NOW, null);
        long tied = sortedPayment(11, 7, LocalDate.of(2026, 11, 1), NOW, null);
        sortedPayment(22, 8, LocalDate.of(2026, 9, 1), NOW.minusHours(2), null);
        sortedPayment(11, 7, LocalDate.of(2026, 9, 1), NOW.minusHours(2), NOW);
        sessionFactory.inTransaction(session -> {
            var reader = new AdminPaymentReader(
                    new JpaRepositoryFactory(session).getRepository(AdminPaymentRepository.class));
            var asc = new ArrayList<Long>();
            var desc = new ArrayList<Long>();
            for (int index = 0; index < 3; index++) {
                var first = reader.findPayments(
                        11L,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        PageRequest.of(index, 1, Sort.by("createdAt")));
                var reverse = reader.findPayments(
                        11L,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        PageRequest.of(index, 1, Sort.by(Sort.Direction.DESC, "createdAt")));
                assertThat(first.getTotalElements()).isEqualTo(3);
                assertThat(reverse.getTotalElements()).isEqualTo(3);
                asc.add(first.getContent().getFirst().getPaymentId());
                desc.add(reverse.getContent().getFirst().getPaymentId());
            }
            assertThat(asc).containsExactly(early, tied, late);
            assertThat(desc).containsExactly(late, tied, early);
        });
    }

    @Test
    void duplicateGroupDateSortPrecedesPagingAndUsesTenantIdAsSecondKey() {
        // 과거 중복 데이터만 이 테스트 컨테이너에서 준비하고 운영 제약은 finally에서 되돌린다.
        withLegacyPaymentDuplicates(() -> {
            for (int count = 0; count < 2; count++) {
                sortedPayment(11, 7, LocalDate.of(2026, 9, 1), NOW, null);
                sortedPayment(11, 8, LocalDate.of(2026, 9, 1), NOW, null);
                sortedPayment(11, 7, LocalDate.of(2026, 10, 1), NOW, null);
            }
            sessionFactory.inTransaction(session -> {
                var reader = new AdminPaymentDuplicateReader(
                        new JpaRepositoryFactory(session).getRepository(AdminPaymentRepository.class),
                        new AdminPaymentIdentityQueryRepository(dataSource));
                List<String> asc = new ArrayList<>();
                List<String> desc = new ArrayList<>();
                for (int index = 0; index < 3; index++) {
                    var ascending = reader.readDuplicateGroups(null, PageRequest.of(index, 1, Sort.by("billingMonth")));
                    var descending = reader.readDuplicateGroups(
                            null, PageRequest.of(index, 1, Sort.by(Sort.Direction.DESC, "billingMonth")));
                    assertThat(ascending.totalElements()).isEqualTo(3);
                    assertThat(descending.totalElements()).isEqualTo(3);
                    var first = ascending.groups().getFirst();
                    var reverse = descending.groups().getFirst();
                    asc.add(first.tenantId() + ":" + first.billingMonth());
                    desc.add(reverse.tenantId() + ":" + reverse.billingMonth());
                }
                assertThat(asc).containsExactly("7:2026-09-01", "8:2026-09-01", "7:2026-10-01");
                assertThat(desc).containsExactly("7:2026-10-01", "8:2026-09-01", "7:2026-09-01");
                assertThat(reader.readDuplicateGroups(7L, PageRequest.of(0, 1, Sort.by("tenantId")))
                                .totalElements())
                        .isEqualTo(2);
            });
        });
    }

    @Test
    void duplicateQueriesRespectSchemaUniquenessAndExcludeDeletedRows() {
        payment(21L, 201L, AUGUST, "MANUAL", null);
        payment(21L, 201L, AUGUST, "MANUAL", NOW);
        payment(22L, 202L, SEPTEMBER, "MANUAL", null);
        payment(23L, 203L, SEPTEMBER, "MANUAL", null);
        payment(23L, 203L, SEPTEMBER, "BANK_AUTO", NOW);

        sessionFactory.inTransaction(session -> {
            var repository = new JpaRepositoryFactory(session).getRepository(AdminPaymentRepository.class);
            // 운영 스키마는 활성 tenant/month 중복을 금지한다. 삭제 이력을 중복으로 집계하지 않아야 한다.
            var page = repository.findDuplicateGroups(
                    null, PageRequest.of(0, 1, Sort.by(Sort.Direction.DESC, "billingMonth")));
            assertThat(page.getTotalElements()).isZero();
            assertThat(repository.findDuplicateGroups(201L, PageRequest.of(0, 20)))
                    .isEmpty();
            assertThat(repository.findDuplicateGroups(203L, PageRequest.of(0, 20)))
                    .isEmpty();
        });
    }

    /** 과거 중복의 그룹 수·식별정보·납부 ID와 페이지 조회 예산은 동일 운영 Reader에서 함께 확인한다. */
    @Test
    void duplicateGroupsKeepCountsFullIdentitiesAndIdsWithBoundedBatchReads() {
        withLegacyPaymentDuplicates(() -> {
            AdminRentalFixture fixture = new AdminRentalFixture(jdbc);
            long owner = fixture.user();
            jdbc.sql("UPDATE users SET email = :email WHERE user_id = :id")
                    .params(Map.of("id", owner, "email", "owner.full." + owner + "@example.com"))
                    .update();
            long property = fixture.property(owner, "검토 건물", null);
            long room = fixture.room(owner, property, "A101");
            long tenant = fixture.tenant(new TenantRow(owner, property, room).name("홍길동"));
            long first = payment(owner, tenant, AUGUST, "MANUAL", null);
            long second = payment(owner, tenant, AUGUST, "MANUAL", null);
            long third = payment(owner, tenant, AUGUST, "BANK_AUTO", null);
            payment(owner, tenant, AUGUST, "MANUAL", NOW);
            sessionFactory.inTransaction(session -> {
                var reader = new AdminPaymentDuplicateReader(
                        new JpaRepositoryFactory(session).getRepository(AdminPaymentRepository.class),
                        new AdminPaymentIdentityQueryRepository(dataSource));
                dataSource.statements.set(0);
                var one = reader.readDuplicateGroups(tenant, PageRequest.of(0, 20));
                int oneGroupQueries = dataSource.statements.get();
                assertThat(oneGroupQueries).isLessThanOrEqualTo(2);
                assertThat(one.totalElements()).isEqualTo(1);
                assertThat(one.groups()).singleElement().satisfies(group -> {
                    assertThat(group.count()).isEqualTo(3);
                    assertThat(group.tenantName()).isEqualTo("홍길동");
                    assertThat(group.roomNumber()).isEqualTo("A101");
                    assertThat(group.propertyId()).isEqualTo(property);
                    assertThat(group.propertyName()).isEqualTo("검토 건물");
                    assertThat(group.userId()).isEqualTo(owner);
                    assertThat(group.userEmail()).isEqualTo("owner.full." + owner + "@example.com");
                    assertThat(group.paymentIds()).containsExactly(first, second, third);
                });
                assertThat(reader.readDuplicateGroups(null, PageRequest.of(0, 1))
                                .totalElements())
                        .isEqualTo(1);
                var singleGroupBeyond = reader.readDuplicateGroups(tenant, PageRequest.of(1, 1));
                assertThat(singleGroupBeyond.totalElements()).isEqualTo(1);
                assertThat(singleGroupBeyond.groups()).isEmpty();

                long septemberFirst = payment(owner, tenant, SEPTEMBER, "MANUAL", null);
                long septemberSecond = payment(owner, tenant, SEPTEMBER, "MANUAL", null);
                long removedTenant = fixture.tenant(
                        new TenantRow(owner, property, fixture.room(owner, property, "B202")).name("과거 이름"));
                long removedFirst = payment(owner, removedTenant, AUGUST, "MANUAL", null);
                long removedSecond = payment(owner, removedTenant, AUGUST, "MANUAL", null);
                deleteRow("tenants", "tenant_id", removedTenant);
                dataSource.statements.set(0);
                var all = reader.readDuplicateGroups(null, PageRequest.of(0, 20));
                assertThat(dataSource.statements.get())
                        .isLessThanOrEqualTo(oneGroupQueries)
                        .isLessThanOrEqualTo(2);
                assertThat(all.totalElements()).isEqualTo(3);
                assertThat(all.groups())
                        .extracting(group -> group.tenantId())
                        .containsExactly(tenant, removedTenant, tenant);
                assertThat(all.groups().get(0).billingMonth()).isEqualTo(SEPTEMBER);
                assertThat(all.groups().get(0).count()).isEqualTo(2);
                assertThat(all.groups().get(0).paymentIds()).containsExactly(septemberFirst, septemberSecond);
                assertThat(all.groups().get(1).count()).isEqualTo(2);
                assertThat(all.groups().get(1).tenantName()).isNull();
                assertThat(all.groups().get(1).propertyId()).isNull();
                assertThat(all.groups().get(1).roomNumber()).isNull();
                assertThat(all.groups().get(1).userEmail()).isNull();
                assertThat(all.groups().get(1).paymentIds()).containsExactly(removedFirst, removedSecond);
                assertThat(all.groups().get(2).billingMonth()).isEqualTo(AUGUST);
                assertThat(all.groups().get(2).count()).isEqualTo(3);
                assertThat(all.groups().get(2).paymentIds()).containsExactly(first, second, third);
                var firstPage = reader.readDuplicateGroups(null, PageRequest.of(0, 1));
                assertThat(firstPage.totalElements()).isEqualTo(3);
                assertThat(firstPage.groups()).singleElement().satisfies(group -> {
                    assertThat(group.tenantId()).isEqualTo(tenant);
                    assertThat(group.billingMonth()).isEqualTo(SEPTEMBER);
                });
                assertThat(reader.readDuplicateGroups(null, PageRequest.of(2, 1))
                                .totalElements())
                        .isEqualTo(3);
                assertThat(reader.readDuplicateGroups(tenant, PageRequest.of(1, 1))
                                .totalElements())
                        .isEqualTo(2);
                var beyond = reader.readDuplicateGroups(tenant, PageRequest.of(2, 1));
                assertThat(beyond.totalElements()).isEqualTo(2);
                assertThat(beyond.groups()).isEmpty();
                var beyondAll = reader.readDuplicateGroups(null, PageRequest.of(3, 1));
                assertThat(beyondAll.totalElements()).isEqualTo(3);
                assertThat(beyondAll.groups()).isEmpty();
            });
        });
    }

    @Test
    void deletedRelatedDisplayInformationIsOmittedWhileThePaymentGroupSurvives() {
        withLegacyPaymentDuplicates(() -> {
            AdminRentalFixture fixture = new AdminRentalFixture(jdbc);
            long owner = fixture.user();
            long property = fixture.property(owner, "과거 건물", null);
            long room = fixture.room(owner, property, "A101");
            long tenant = fixture.tenant(new TenantRow(owner, property, room).name("홍길동"));
            long first = payment(owner, tenant, AUGUST, "MANUAL", null);
            long second = payment(owner, tenant, AUGUST, "MANUAL", null);
            deleteRow("properties", "property_id", property);
            deleteRow("rooms", "room_id", room);
            deleteRow("users", "user_id", owner);
            var identities = new AdminPaymentIdentityQueryRepository(dataSource)
                    .findDuplicateGroups(List.of(new AdminPaymentDuplicateKey(tenant, AUGUST)));
            assertThat(identities.values()).singleElement().satisfies(identity -> {
                assertThat(identity.tenantName()).isEqualTo("홍길동");
                assertThat(identity.paymentIds()).containsExactly(first, second);
                assertThat(identity.propertyId()).isNull();
                assertThat(identity.propertyName()).isNull();
                assertThat(identity.roomNumber()).isNull();
                assertThat(identity.userId()).isNull();
                assertThat(identity.userEmail()).isNull();
            });
        });
    }

    private void withLegacyPaymentDuplicates(Runnable assertions) {
        // 이 클래스의 다른 테스트는 운영 제약을 전제하므로 과거 데이터 검증이 실패해도 반드시 복구한다.
        jdbc.sql("DROP INDEX ux_payments_tenant_billing_month").update();
        try {
            assertions.run();
        } finally {
            jdbc.sql("DELETE FROM payments").update();
            jdbc.sql("""
                            CREATE UNIQUE INDEX ux_payments_tenant_billing_month
                                ON payments (tenant_id, billing_month)
                                WHERE deleted_at IS NULL
                            """).update();
        }
    }

    private void deleteRow(String table, String column, long id) {
        jdbc.sql("UPDATE " + table + " SET deleted_at = :now WHERE " + column + " = :id")
                .params(Map.of("now", NOW, "id", id))
                .update();
    }

    @Test
    void roomUpsertCreatesOnlyOneActiveRoomPerNameAndIgnoresDeletedRooms() {
        AdminRoomUpsertRepository upsert = new AdminRoomUpsertRepository(jdbc);
        long deleted = room(41L, 401L, "101", NOW);

        assertThat(upsert.insertActiveIfAbsent(41L, 401L, "101")).isTrue();
        assertThat(upsert.insertActiveIfAbsent(41L, 401L, "101")).isFalse();
        assertThat(upsert.insertActiveIfAbsent(41L, 402L, "101")).isTrue();

        Map<String, Object> created = jdbc.sql("""
                        SELECT * FROM rooms WHERE property_id = 401 AND name = '101' AND deleted_at IS NULL
                        """).query().singleRow();
        assertThat(created.get("room_id")).isNotEqualTo(deleted);
        assertThat(created.get("user_id")).isEqualTo(41L);
        assertThat(created.get("created_at")).isNotNull().isEqualTo(created.get("updated_at"));
    }

    @Test
    void lockQueriesAndRoomResolutionRunOnPostgres() {
        long property = property(51L, "건물");
        long room = room(51L, property, "101", null);
        long parkingRoom = room(51L, property, null, null);
        long tenant = tenant(51L, property, room, LocalDate.of(2026, 1, 1), null);

        sessionFactory.inTransaction(session -> {
            var factoryForSession = new JpaRepositoryFactory(session);
            var tenants = factoryForSession.getRepository(AdminTenantRepository.class);
            var rooms = factoryForSession.getRepository(AdminRoomRepository.class);
            var properties = factoryForSession.getRepository(AdminPropertyRepository.class);
            assertThat(properties.findActiveByPropertyIdForUpdate(property)).isPresent();
            assertThat(tenants.findActiveByTenantIdForUpdate(tenant)).isPresent();
            assertThat(rooms.findByIdForUpdate(room)).isPresent();
            assertThat(rooms.findAllActiveByPropertyIdForUpdate(property))
                    .extracting(AdminRoom::getRoomId)
                    .containsExactly(room, parkingRoom);
            AdminRoomNameReader roomNames = new AdminRoomNameReader(rooms);
            assertThat(roomNames.resolve(room)).isEqualTo("101");
            assertThat(roomNames.resolve(parkingRoom)).isEqualTo("주차");
            assertThat(tenants.findOverlappingTenantIds(room, LocalDate.of(2026, 6, 1), LocalDate.of(9999, 12, 31)))
                    .containsExactly(tenant);
            assertThat(tenants.findOverlappingTenantIdsExcluding(
                            room, tenant, LocalDate.of(2026, 6, 1), LocalDate.of(9999, 12, 31)))
                    .isEmpty();
            // 계정 행이 없으면 등록 수를 돌려주지 않는다.
            assertThat(tenants.findRegisteredTenantCountByActiveUserId(51L)).isEmpty();
        });

        user(51L, null);
        user(52L, NOW);
        tenant(51L, property, room(51L, property, "102", null), LocalDate.of(2026, 1, 1), null);
        jdbc.sql("UPDATE tenants SET deleted_at = :now WHERE tenant_id = :tenantId")
                .param("now", NOW)
                .param("tenantId", tenant)
                .update();
        sessionFactory.inTransaction(session -> {
            var tenants = new JpaRepositoryFactory(session).getRepository(AdminTenantRepository.class);
            assertThat(tenants.findRegisteredTenantCountByActiveUserId(51L)).contains(1L);
            assertThat(tenants.findRegisteredTenantCountByActiveUserId(52L)).isEmpty();
        });
    }

    @Test
    void classifierFindsTheOperationalConstraintNames() {
        AdminConstraintViolationClassifier classifier = new AdminConstraintViolationClassifier();
        long property = property(61L, "건물");
        long room = room(61L, property, "101", null);
        tenant(61L, property, room, LocalDate.of(2026, 1, 1), null);
        payment(61L, 601L, AUGUST, "MANUAL", null);

        // 기간 중복은 승인 입력을 확인하는 업무 경계가 소유하며 DB는 승인된 계약도 저장한다.
        tenant(61L, property, room, LocalDate.of(2026, 3, 1), null);
        assertThatThrownBy(() -> payment(61L, 601L, AUGUST, "MANUAL", null))
                .satisfies(exception -> assertThat(classifier.matches(exception, "ux_payments_tenant_billing_month"))
                        .isTrue());
    }

    private long sortedPayment(
            long userId, long tenantId, LocalDate month, LocalDateTime createdAt, LocalDateTime deletedAt) {
        return jdbc.sql("""
                        INSERT INTO payments(user_id, tenant_id, billing_month, paid_at, amount, rent_amount,
                            maintenance_amount, payment_source, created_at, updated_at, deleted_at)
                        VALUES (:userId, :tenantId, :month, :month, 1000, 1000, 0, 'MANUAL', :createdAt, :createdAt, :deletedAt)
                        RETURNING payment_id
                        """)
                .param("userId", userId)
                .param("tenantId", tenantId)
                .param("month", month)
                .param("createdAt", createdAt)
                .param("deletedAt", deletedAt)
                .query(Long.class)
                .single();
    }

    private long payment(long userId, long tenantId, LocalDate month, String source, LocalDateTime deletedAt) {
        return jdbc.sql("""
                        INSERT INTO payments (user_id, tenant_id, billing_month, paid_at, amount, rent_amount,
                                              maintenance_amount, payment_source, created_at, updated_at, deleted_at)
                        VALUES (:userId, :tenantId, :month, :paidAt, 100000, 100000, 0, :source, :now, :now, :deletedAt)
                        RETURNING payment_id
                        """)
                .param("userId", userId)
                .param("tenantId", tenantId)
                .param("month", month)
                .param("paidAt", LocalDate.of(2026, 10, 5))
                .param("source", source)
                .param("now", NOW)
                .param("deletedAt", deletedAt)
                .query(Long.class)
                .single();
    }

    private void user(long userId, LocalDateTime deletedAt) {
        jdbc.sql("""
                        INSERT INTO users (user_id, provider, email, user_status, notify_due, notify_overdue,
                                           created_at, updated_at, deleted_at)
                        VALUES (:userId, 'KAKAO', :email, 'VERIFIED', true, true, :now, :now, :deletedAt)
                        """)
                .param("userId", userId)
                .param("email", userId + "@example.com")
                .param("now", NOW)
                .param("deletedAt", deletedAt)
                .update();
    }

    private long property(long userId, String name) {
        return jdbc.sql("""
                        INSERT INTO properties (user_id, name, created_at, updated_at)
                        VALUES (:userId, :name, :now, :now) RETURNING property_id
                        """)
                .param("userId", userId)
                .param("name", name)
                .param("now", NOW)
                .query(Long.class)
                .single();
    }

    private long room(long userId, long propertyId, String name, LocalDateTime deletedAt) {
        return jdbc.sql("""
                        INSERT INTO rooms (user_id, property_id, name, created_at, updated_at, deleted_at)
                        VALUES (:userId, :propertyId, :name, :now, :now, :deletedAt) RETURNING room_id
                        """)
                .param("userId", userId)
                .param("propertyId", propertyId)
                .param("name", name)
                .param("now", NOW)
                .param("deletedAt", deletedAt)
                .query(Long.class)
                .single();
    }

    private long tenant(long userId, long propertyId, long roomId, LocalDate startDate, LocalDate endDate) {
        return jdbc.sql("""
                        INSERT INTO tenants (user_id, property_id, room_id, name, phone, rent_price, maintenance_fee,
                                             deposit_amount, payment_day, billing_timing, rent_billing_cycle,
                                             start_date, end_date, notify_enabled, created_at, updated_at)
                        VALUES (:userId, :propertyId, :roomId, '홍길동', '010-1234-5678', 500000, 0, 0, 10, 'PREPAID',
                                'MONTHLY', :startDate, :endDate, true, :now, :now)
                        RETURNING tenant_id
                        """)
                .param("userId", userId)
                .param("propertyId", propertyId)
                .param("roomId", roomId)
                .param("startDate", startDate)
                .param("endDate", endDate)
                .param("now", NOW)
                .query(Long.class)
                .single();
    }

    /** 관리자 임대 매핑만 올려 운영 스키마와 컬럼 정의가 맞는지 검증한다. 감사 콜백은 쓰지 않는다. */
    private static SessionFactory createSessionFactory() {
        Configuration configuration = new Configuration()
                .addAnnotatedClass(AdminProperty.class)
                .addAnnotatedClass(AdminRoom.class)
                .addAnnotatedClass(AdminTenant.class)
                .addAnnotatedClass(AdminTenantBillingPolicy.class)
                .addAnnotatedClass(AdminPayment.class)
                .addAnnotatedClass(AdminExpense.class)
                .addAnnotatedClass(AdminExpenseException.class)
                .setProperty("hibernate.hbm2ddl.auto", "validate")
                .setProperty("hibernate.jpa_callbacks.enabled", "false");
        configuration.getProperties().put("hibernate.connection.datasource", dataSource);
        return configuration.buildSessionFactory();
    }

    /** 실제 준비한 조회 statement 수를 세어 그룹 수에 따른 N+1 증가를 검출한다. */
    private static final class CountingDataSource extends DelegatingDataSource {
        private final AtomicInteger statements = new AtomicInteger();

        private CountingDataSource(DataSource delegate) {
            super(delegate);
        }

        @Override
        public Connection getConnection() throws SQLException {
            return counted(super.getConnection());
        }

        @Override
        public Connection getConnection(String username, String password) throws SQLException {
            return counted(super.getConnection(username, password));
        }

        private Connection counted(Connection connection) {
            return (Connection) Proxy.newProxyInstance(
                    Connection.class.getClassLoader(), new Class<?>[] {Connection.class}, (proxy, method, args) -> {
                        if (method.getName().equals("prepareStatement")) statements.incrementAndGet();
                        try {
                            return method.invoke(connection, args);
                        } catch (InvocationTargetException exception) {
                            throw exception.getCause();
                        }
                    });
        }
    }
}

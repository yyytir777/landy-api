package com.landy.core.rental.contact.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import jakarta.persistence.EntityManagerFactory;

import org.hibernate.SessionFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.landy.core.fixture.SharedPostgres;
import com.landy.core.rental.expense.implementation.RecurringExpenseManager;
import com.landy.core.rental.payment.implementation.PaymentAllocationPolicy;
import com.landy.core.rental.payment.implementation.calculation.DefaultPaymentRuleEngine;
import com.landy.core.rental.property.implementation.PropertyReader;
import com.landy.core.rental.property.implementation.PropertyRemover;
import com.landy.core.rental.property.implementation.PropertySummaryCalculator;
import com.landy.core.rental.property.implementation.PropertySummaryReader;
import com.landy.core.rental.room.implementation.RoomManager;
import com.landy.core.rental.room.implementation.RoomNameResolver;
import com.landy.core.rental.tenant.implementation.OldestOutstandingBillingCalculator;
import com.landy.core.rental.tenant.implementation.TenantBillingDataLoader;
import com.landy.core.support.CoreJpaTestConfiguration;
import com.landy.core.user.implementation.UserReader;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;
import com.landy.usecases.rental.contact.application.ContactQueryUseCase;
import com.landy.usecases.rental.contact.application.ManagementContactUseCase;
import com.landy.usecases.rental.contact.application.dto.ContactDirectoryResponse;
import com.landy.usecases.rental.contact.application.dto.ContactPropertyResponse;
import com.landy.usecases.rental.contact.application.dto.CreateManagementContactCommand;
import com.landy.usecases.rental.contact.application.dto.ManagementContactItem;
import com.landy.usecases.rental.contact.application.dto.ManagementContactResponse;
import com.landy.usecases.rental.contact.application.dto.TenantContactItem;
import com.landy.usecases.rental.contact.application.dto.UpdateManagementContactCommand;
import com.landy.usecases.rental.property.application.dto.PropertyTenantSummary;
import com.landy.usecases.rental.tenant.application.type.ExternalContractType;
import com.landy.usecases.rental.tenant.application.type.ExternalTenantCollectionStatus;

/** 한 PostgreSQL/Flyway 컨텍스트에서 통합 목록, 거래 원자성, 소유권과 활성 연결 제약을 확인한다. */
@Testcontainers(disabledWithoutDocker = true)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@SpringBootTest(
        classes = CoreJpaTestConfiguration.class,
        properties = {
            "spring.flyway.enabled=true", "spring.flyway.postgresql.transactional-lock=false",
            "spring.jpa.hibernate.ddl-auto=validate", "spring.jpa.properties.hibernate.generate_statistics=true"
        })
@Import({
    ContactDirectoryPostgresTest.ContactConfiguration.class,
    PropertyReader.class,
    PropertySummaryReader.class,
    PropertySummaryCalculator.class,
    TenantBillingDataLoader.class,
    OldestOutstandingBillingCalculator.class,
    DefaultPaymentRuleEngine.class,
    PaymentAllocationPolicy.class,
    RoomNameResolver.class,
    UserReader.class,
    PropertyRemover.class
})
class ContactDirectoryPostgresTest {
    static final SharedPostgres.Database POSTGRES = SharedPostgres.newDatabase();

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private static final LocalDate TODAY = LocalDate.of(2026, 10, 16);
    private static final LocalDateTime NOW = TODAY.atTime(12, 0);

    @Autowired
    private ContactQueryUseCase directory;

    @Autowired
    private ManagementContactUseCase contacts;

    @Autowired
    private PropertySummaryReader summaries;

    @Autowired
    private PropertyRemover propertyRemover;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private EntityManagerFactory entityManagerFactory;

    @MockitoBean
    private RoomManager roomManager;

    @MockitoBean
    private RecurringExpenseManager recurringExpenseManager;

    private long owner;
    private long property;

    @DynamicPropertySource
    static void postgres(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
    }

    @BeforeEach
    void seedOwner() {
        owner = user();
        property = property(owner, "건물 A");
    }

    @Test
    void oneDirectoryIncludesEmptyPropertiesMixedIdentityAndExistingBillingPolicy() {
        long empty = property(owner, "건물 B");
        long otherOwner = user();
        long foreign = property(otherOwner, "타인 건물");
        long deletedProperty = property(owner, "삭제 건물");
        jdbc.update("UPDATE properties SET deleted_at = ? WHERE property_id = ?", NOW, deletedProperty);
        long expired = tenant(owner, property, TODAY.minusMonths(2), TODAY.minusDays(1));
        long expiresToday = tenant(owner, property, TODAY.withDayOfMonth(1), TODAY);
        long originalPaidId = tenant(owner, property, TODAY.withDayOfMonth(1), null);
        long paid = 9_000_000_000L + owner;
        jdbc.update("UPDATE tenants SET tenant_id = ? WHERE tenant_id = ?", paid, originalPaidId);
        jdbc.update("UPDATE tenant_billing_policies SET tenant_id = ? WHERE tenant_id = ?", paid, originalPaidId);
        long overdue = tenant(owner, property, TODAY.minusMonths(2).withDayOfMonth(1), null);
        long future = tenant(owner, property, TODAY.plusMonths(1).withDayOfMonth(1), null);
        long parking = tenant(owner, property, TODAY.withDayOfMonth(1), null);
        jdbc.update(
                "UPDATE rooms SET name = NULL WHERE room_id = (SELECT room_id FROM tenants WHERE tenant_id = ?)",
                parking);
        jdbc.update(
                "UPDATE tenants SET contract_type = 'PARKING', parking_enabled = true, vehicle_number = '12가3456' WHERE tenant_id = ?",
                parking);
        tenant(otherOwner, foreign, TODAY.withDayOfMonth(1), null);
        jdbc.update("""
                INSERT INTO payments (user_id, tenant_id, billing_month, paid_at, amount, rent_amount,
                                      maintenance_amount, payment_source, created_at, updated_at)
                VALUES (?, ?, DATE '2026-10-01', DATE '2026-10-05', 550000, 500000, 50000, 'MANUAL', ?, ?)
                """, owner, paid, NOW, NOW);
        // 숫자 ID가 같아도 세입자와 관리 연락처는 서로 다른 행이다.
        jdbc.update("""
                INSERT INTO management_contacts (management_contact_id, user_id, name, phone, created_at, updated_at)
                VALUES (?, ?, '전기 업체', '0212345678', ?, ?)
                """, paid, owner, NOW, NOW);
        jdbc.queryForObject(
                "SELECT setval(pg_get_serial_sequence('management_contacts', 'management_contact_id'), (SELECT max(management_contact_id) FROM management_contacts))",
                Long.class);
        link(paid, property);
        link(paid, empty);
        link(paid, deletedProperty);
        link(paid, foreign); // 논리 FK 오염이 응답의 소유 경계를 넘으면 안 된다.
        contacts.createManagementContact(otherOwner, create("외부 연락처", List.of(foreign)));

        ContactDirectoryResponse result = directory.getContacts(owner);
        assertThat(result.asOfDate()).isEqualTo(TODAY);
        assertThat(result.billingMonth()).isEqualTo("2026-10");
        assertThat(result.hasRegisteredTenants()).isTrue();
        assertThat(result.defaultPropertyId()).isEqualTo(property);
        assertThat(result.properties())
                .extracting(ContactPropertyResponse::propertyId)
                .containsExactly(property, empty);
        Map<Long, TenantContactItem> tenantRows = result.items().stream()
                .filter(TenantContactItem.class::isInstance)
                .map(TenantContactItem.class::cast)
                .collect(Collectors.toMap(TenantContactItem::tenantId, Function.identity()));
        assertThat(tenantRows)
                .containsOnlyKeys(expiresToday, paid, overdue, future, parking)
                .doesNotContainKey(expired);
        assertThat(tenantRows.get(expiresToday).endDate()).isEqualTo(TODAY);
        assertThat(tenantRows.get(paid).collectionStatus()).isEqualTo(ExternalTenantCollectionStatus.PAID);
        assertThat(tenantRows.get(overdue).collectionStatus()).isEqualTo(ExternalTenantCollectionStatus.OVERDUE);
        assertThat(tenantRows.get(future).collectionStatus()).isNull();
        assertThat(tenantRows.get(parking).contractType()).isEqualTo(ExternalContractType.PARKING);
        assertThat(tenantRows.get(parking).roomNumber()).isEqualTo("주차");
        Map<Long, PropertyTenantSummary> summary =
                summaries.getPropertySummary(owner, property, YearMonth.from(TODAY)).tenants().stream()
                        .collect(Collectors.toMap(PropertyTenantSummary::tenantId, Function.identity()));
        tenantRows
                .values()
                .forEach(row -> assertThat(row.collectionStatus())
                        .isEqualTo(
                                summary.containsKey(row.tenantId())
                                        ? summary.get(row.tenantId()).status()
                                        : null));
        assertThat(result.items().stream()
                        .filter(ManagementContactItem.class::isInstance)
                        .map(ManagementContactItem.class::cast))
                .singleElement()
                .satisfies(row -> {
                    assertThat(row.managementContactId()).isEqualTo(paid);
                    assertThat(row.propertyIds()).containsExactlyInAnyOrder(property, empty);
                });
    }

    @Test
    void expiredContractsStillCountAsRegisteredAndUnlinkedContactsNeedNoBuildings() {
        tenant(owner, property, TODAY.minusMonths(2), TODAY.minusDays(1));
        long alphabeticallyFirst = property(owner, "가장 앞 건물");
        ContactDirectoryResponse expired = directory.getContacts(owner);
        assertThat(expired.defaultPropertyId()).isEqualTo(alphabeticallyFirst);
        assertThat(expired.properties())
                .extracting(ContactPropertyResponse::propertyId)
                .containsExactly(alphabeticallyFirst, property);
        assertThat(expired.hasRegisteredTenants()).isTrue();
        assertThat(expired.items()).isEmpty();
        long noProperties = user();
        contacts.createManagementContact(noProperties, create("대표번호", List.of()));
        ContactDirectoryResponse unlinked = directory.getContacts(noProperties);
        assertThat(unlinked.properties()).isEmpty();
        assertThat(unlinked.defaultPropertyId()).isNull();
        assertThat(unlinked.hasRegisteredTenants()).isFalse();
        assertThat(unlinked.items())
                .singleElement()
                .satisfies(row -> assertThat(row.propertyIds()).isEmpty());
    }

    @Test
    void oneTimeDirectoryKeepsPaidContractPaidAfterTwelveMonthsAndCarriesUnsettledRent() {
        LocalDate start = LocalDate.of(2025, 10, 20);
        LocalDate end = LocalDate.of(2027, 10, 19);
        long paid = tenant(owner, property, start, end);
        long outstanding = tenant(owner, property, start, end);
        billingTerms(paid, 8_000_000L, 0L, 5, "PREPAID", "ONE_TIME");
        billingTerms(outstanding, 8_000_000L, 0L, 5, "PREPAID", "ONE_TIME");
        jdbc.update("""
                INSERT INTO payments (user_id, tenant_id, billing_month, paid_at, amount, rent_amount,
                                      maintenance_amount, payment_source, created_at, updated_at)
                VALUES (?, ?, DATE '2025-10-01', DATE '2025-10-20', 8000000, 8000000, 0, 'MANUAL', ?, ?)
                """, owner, paid, NOW, NOW);
        long management = contacts.createManagementContact(owner, create("전기 업체", List.of(property)));

        ContactDirectoryResponse result = directory.getContacts(owner);
        Map<Long, TenantContactItem> tenantRows = result.items().stream()
                .filter(TenantContactItem.class::isInstance)
                .map(TenantContactItem.class::cast)
                .collect(Collectors.toMap(TenantContactItem::tenantId, Function.identity()));

        assertThat(tenantRows).containsOnlyKeys(paid, outstanding);
        assertThat(tenantRows.get(paid).collectionStatus()).isEqualTo(ExternalTenantCollectionStatus.PAID);
        assertThat(tenantRows.get(outstanding).collectionStatus()).isEqualTo(ExternalTenantCollectionStatus.OVERDUE);
        assertThat(result.items().stream()
                        .filter(ManagementContactItem.class::isInstance)
                        .map(ManagementContactItem.class::cast))
                .singleElement()
                .satisfies(row -> assertThat(row.managementContactId()).isEqualTo(management));
    }

    @Test
    void monthlyPostpaidDirectoryUsesTheActualNextMonthDueDateForBadges() {
        LocalDate start = LocalDate.of(2026, 9, 1);
        long beforeDueDate = tenant(owner, property, start, null);
        long afterDueDate = tenant(owner, property, start, null);
        billingTerms(beforeDueDate, 500_000L, 50_000L, 20, "POSTPAID", "MONTHLY");
        billingTerms(afterDueDate, 500_000L, 50_000L, 5, "POSTPAID", "MONTHLY");

        Map<Long, TenantContactItem> tenantRows = directory.getContacts(owner).items().stream()
                .filter(TenantContactItem.class::isInstance)
                .map(TenantContactItem.class::cast)
                .collect(Collectors.toMap(TenantContactItem::tenantId, Function.identity()));

        assertThat(tenantRows.get(beforeDueDate).collectionStatus())
                .isEqualTo(ExternalTenantCollectionStatus.SCHEDULED);
        assertThat(tenantRows.get(afterDueDate).collectionStatus()).isEqualTo(ExternalTenantCollectionStatus.UNPAID);
    }

    @Test
    void sourceReadsStayConstantWhenBuildingsTenantsAndContactsGrow() {
        tenant(owner, property, TODAY.withDayOfMonth(1), null);
        contacts.createManagementContact(owner, create("첫 연락처", List.of(property)));
        long initial = readQueryCount();
        for (int building = 0; building < 4; building++) {
            long id = property(owner, "추가 " + building);
            for (int row = 0; row < 4; row++) tenant(owner, id, TODAY.withDayOfMonth(1), null);
            contacts.createManagementContact(owner, create("업체 " + building, List.of(property, id)));
        }
        long expanded = readQueryCount();
        assertThat(expanded).as("건물·연락처별 N+1 없이 원천을 일괄 조회한다").isEqualTo(initial).isLessThanOrEqualTo(9);
    }

    @Test
    void missingRequiredSourceFailsRatherThanBecomingAnEmptySuccess() {
        long id = tenant(owner, property, TODAY.withDayOfMonth(1), null);
        jdbc.update(
                "UPDATE rooms SET deleted_at = ? WHERE room_id = (SELECT room_id FROM tenants WHERE tenant_id = ?)",
                NOW,
                id);
        assertBusinessFailure(() -> directory.getContacts(owner), ErrorCode.INTERNAL_ERROR);
    }

    @Test
    void writesNormalizeTextReplaceLinksAndKeepDeleteIdempotent() {
        long second = property(owner, "건물 B");
        long id = contacts.createManagementContact(
                owner,
                new CreateManagementContactCommand(
                        "  한빛 전기  ", " +82 (2) 1234-5678 ", "  전기  ", "  방문 전 전화  ", List.of(property, second)));
        ManagementContactResponse created = contacts.getManagementContact(owner, id);
        assertThat(created.name()).isEqualTo("한빛 전기");
        assertThat(created.phone()).isEqualTo("+82212345678");
        assertThat(created.serviceLabel()).isEqualTo("전기");
        assertThat(created.memo()).isEqualTo("방문 전 전화");
        contacts.updateManagementContact(
                owner, id, new UpdateManagementContactCommand(null, null, null, null, null, true, List.of(second)));
        ManagementContactResponse changed = contacts.getManagementContact(owner, id);
        assertThat(changed.propertyIds()).containsExactly(second);
        assertThat(changed.memo()).isNull();
        assertThat(changed.serviceLabel()).isEqualTo("전기");
        contacts.updateManagementContact(
                owner,
                id,
                new UpdateManagementContactCommand(null, null, null, null, true, null, List.of(property, second)));
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM management_contact_properties WHERE management_contact_id = ? AND property_id = ?",
                        Integer.class,
                        id,
                        property))
                .isEqualTo(2);
        contacts.updateManagementContact(
                owner, id, new UpdateManagementContactCommand(null, null, null, null, null, null, List.of()));
        assertThat(contacts.getManagementContact(owner, id).propertyIds()).isEmpty();
        contacts.deleteManagementContact(owner, id);
        Map<String, Object> deleted =
                jdbc.queryForMap("SELECT * FROM management_contacts WHERE management_contact_id = ?", id);
        contacts.deleteManagementContact(owner, id);
        assertThat(jdbc.queryForMap("SELECT * FROM management_contacts WHERE management_contact_id = ?", id))
                .isEqualTo(deleted);
        assertThat(deleted.get("deleted_at")).isNotNull();
        assertBusinessFailure(() -> contacts.getManagementContact(owner, id), ErrorCode.MANAGEMENT_CONTACT_NOT_FOUND);
        assertThat(directory.getContacts(owner).items()).isEmpty();
    }

    @Test
    void foreignDeletedAndMissingPropertiesRejectEveryWriteAtomically() {
        long foreign = property(user(), "타인 건물");
        long deleted = property(owner, "삭제 건물");
        jdbc.update("UPDATE properties SET deleted_at = ? WHERE property_id = ?", NOW, deleted);
        long id = contacts.createManagementContact(owner, create("보존 이름", List.of(property)));
        for (long invalid : new long[] {foreign, deleted, Long.MAX_VALUE}) {
            ErrorCode error = invalid == foreign ? ErrorCode.PROPERTY_FORBIDDEN : ErrorCode.PROPERTY_NOT_FOUND;
            assertBusinessFailure(
                    () -> contacts.createManagementContact(owner, create("실패", List.of(property, invalid))), error);
            assertBusinessFailure(
                    () -> contacts.updateManagementContact(
                            owner,
                            id,
                            new UpdateManagementContactCommand(
                                    "바뀌면 안 됨", null, null, null, null, null, List.of(property, invalid))),
                    error);
            assertThat(contacts.getManagementContact(owner, id).name()).isEqualTo("보존 이름");
            assertThat(contacts.getManagementContact(owner, id).propertyIds()).containsExactly(property);
            assertThat(jdbc.queryForObject(
                            "SELECT count(*) FROM management_contacts WHERE user_id = ?", Integer.class, owner))
                    .isOne();
        }
        long stranger = user();
        assertBusinessFailure(
                () -> contacts.getManagementContact(stranger, id), ErrorCode.MANAGEMENT_CONTACT_NOT_FOUND);
        assertBusinessFailure(
                () -> contacts.updateManagementContact(
                        stranger, id, new UpdateManagementContactCommand("탈취", null, null, null, null, null, null)),
                ErrorCode.MANAGEMENT_CONTACT_NOT_FOUND);
        assertBusinessFailure(
                () -> contacts.deleteManagementContact(stranger, id), ErrorCode.MANAGEMENT_CONTACT_NOT_FOUND);
    }

    @Test
    void deletedAndMissingUsersCannotWriteContactsOrLinks() {
        for (boolean missing : new boolean[] {false, true}) {
            long scopedOwner = user();
            long scopedProperty = property(scopedOwner, "계정 검증");
            long id = contacts.createManagementContact(scopedOwner, create("기존 업체", List.of(scopedProperty)));
            if (missing) {
                jdbc.update("DELETE FROM users WHERE user_id = ?", scopedOwner);
            } else {
                jdbc.update("UPDATE users SET deleted_at = ?, updated_at = ? WHERE user_id = ?", NOW, NOW, scopedOwner);
            }
            List<Map<String, Object>> contactsBefore =
                    jdbc.queryForList("SELECT * FROM management_contacts WHERE user_id = ?", scopedOwner);
            List<Map<String, Object>> linksBefore = jdbc.queryForList(
                    "SELECT * FROM management_contact_properties WHERE management_contact_id = ?", id);

            assertBusinessFailure(
                    () -> contacts.createManagementContact(scopedOwner, create("거절할 업체", List.of(scopedProperty))),
                    ErrorCode.USER_NOT_FOUND);
            assertBusinessFailure(
                    () -> contacts.updateManagementContact(
                            scopedOwner,
                            id,
                            new UpdateManagementContactCommand("변경할 업체", null, null, null, null, null, List.of())),
                    ErrorCode.USER_NOT_FOUND);
            assertBusinessFailure(() -> contacts.deleteManagementContact(scopedOwner, id), ErrorCode.USER_NOT_FOUND);

            assertThat(jdbc.queryForList("SELECT * FROM management_contacts WHERE user_id = ?", scopedOwner))
                    .isEqualTo(contactsBefore);
            assertThat(jdbc.queryForList(
                            "SELECT * FROM management_contact_properties WHERE management_contact_id = ?", id))
                    .isEqualTo(linksBefore);
        }
    }

    @Test
    void invalidIdentifiersAndContradictoryPatchNeverMutateExistingContact() {
        long id = contacts.createManagementContact(owner, create("원래 이름", List.of(property)));
        for (List<Long> ids : List.of(List.of(property, property), List.of(0L), List.of(-1L))) {
            assertBusinessFailure(
                    () -> contacts.createManagementContact(owner, create("오류", ids)), ErrorCode.REQUEST_BODY_INVALID);
        }
        assertBusinessFailure(
                () -> contacts.updateManagementContact(
                        owner, id, new UpdateManagementContactCommand(null, null, "전기", null, true, null, null)),
                ErrorCode.REQUEST_BODY_INVALID);
        assertBusinessFailure(
                () -> contacts.updateManagementContact(
                        owner, id, new UpdateManagementContactCommand(null, null, null, null, false, false, null)),
                ErrorCode.REQUEST_BODY_INVALID);
        assertThat(contacts.getManagementContact(owner, id).name()).isEqualTo("원래 이름");
    }

    @Test
    void postgresActiveLinkUniquenessAllowsReconnectionAndDuplicatePhoneContacts() {
        long id = contacts.createManagementContact(owner, create("첫 업체", List.of(property)));
        contacts.createManagementContact(owner, create("같은 번호 업체", List.of()));
        assertThatThrownBy(() -> link(id, property)).isInstanceOf(DataIntegrityViolationException.class);
        contacts.updateManagementContact(
                owner, id, new UpdateManagementContactCommand(null, null, null, null, null, null, List.of()));
        contacts.updateManagementContact(
                owner, id, new UpdateManagementContactCommand(null, null, null, null, null, null, List.of(property)));
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM management_contact_properties WHERE management_contact_id = ?",
                        Integer.class,
                        id))
                .isEqualTo(2);
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM management_contact_properties WHERE management_contact_id = ? AND deleted_at IS NULL",
                        Integer.class,
                        id))
                .isOne();
        assertThat(directory.getContacts(owner).items()).hasSize(2);
    }

    @Test
    void propertyDeletionRemovesOnlyLinksAndKeepsContactAfterLastLink() {
        property(owner, "남는 빈 건물");
        long id = contacts.createManagementContact(owner, create("전기 업체", List.of(property)));
        propertyRemover.remove(owner, property);
        assertThat(contacts.getManagementContact(owner, id).propertyIds()).isEmpty();
        assertThat(directory.getContacts(owner).items())
                .singleElement()
                .satisfies(row -> assertThat(row.name()).isEqualTo("전기 업체"));
        assertThat(jdbc.queryForObject(
                        "SELECT deleted_at IS NOT NULL AND updated_at >= deleted_at FROM management_contact_properties WHERE management_contact_id = ?",
                        Boolean.class,
                        id))
                .isTrue();
    }

    private long readQueryCount() {
        var statistics = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
        statistics.clear();
        directory.getContacts(owner);
        return statistics.getPrepareStatementCount();
    }

    private long user() {
        return jdbc.queryForObject("""
                INSERT INTO users (provider, email, user_status, notify_due, alimtalk_enabled, notify_overdue,
                                   notify_contract_expiry, created_at, updated_at)
                VALUES ('KAKAO', ?, 'VERIFIED', true, true, true, true, ?, ?) RETURNING user_id
                """, Long.class, UUID.randomUUID() + "@example.com", NOW, NOW);
    }

    private long property(long ownerId, String name) {
        return jdbc.queryForObject(
                "INSERT INTO properties (user_id, name, created_at, updated_at) VALUES (?, ?, ?, ?) RETURNING property_id",
                Long.class,
                ownerId,
                name,
                NOW,
                NOW);
    }

    private long tenant(long ownerId, long propertyId, LocalDate start, LocalDate end) {
        long room = jdbc.queryForObject(
                "INSERT INTO rooms (user_id, property_id, name, created_at, updated_at) VALUES (?, ?, ?, ?, ?) RETURNING room_id",
                Long.class,
                ownerId,
                propertyId,
                UUID.randomUUID().toString(),
                NOW,
                NOW);
        long tenant = jdbc.queryForObject("""
                INSERT INTO tenants (user_id, property_id, room_id, name, phone, rent_price, maintenance_fee,
                                     deposit_amount, payment_day, start_date, end_date, notify_enabled, created_at, updated_at)
                VALUES (?, ?, ?, '임차인', '010-1234-5678', 500000, 50000, 10000000, 5, ?, ?, true, ?, ?) RETURNING tenant_id
                """, Long.class, ownerId, propertyId, room, start, end, NOW, NOW);
        jdbc.update("""
                INSERT INTO tenant_billing_policies (tenant_id, effective_from_month, rent_price, maintenance_fee, payment_day, created_at, updated_at)
                VALUES (?, ?, 500000, 50000, 5, ?, ?)
                """, tenant, start.withDayOfMonth(1), NOW, NOW);
        return tenant;
    }

    private void link(long contact, long building) {
        jdbc.update("""
                INSERT INTO management_contact_properties (management_contact_id, property_id, created_at, updated_at)
                VALUES (?, ?, ?, ?)
                """, contact, building, NOW, NOW);
    }

    private void billingTerms(long tenantId, long rent, long maintenance, int day, String timing, String cycle) {
        jdbc.update("""
                UPDATE tenants SET rent_price = ?, maintenance_fee = ?, payment_day = ?,
                                   billing_timing = ?, rent_billing_cycle = ? WHERE tenant_id = ?
                """, rent, maintenance, day, timing, cycle, tenantId);
        jdbc.update("""
                UPDATE tenant_billing_policies SET rent_price = ?, maintenance_fee = ?, payment_day = ?,
                                                   billing_timing = ?, rent_billing_cycle = ? WHERE tenant_id = ?
                """, rent, maintenance, day, timing, cycle, tenantId);
    }

    private CreateManagementContactCommand create(String name, List<Long> ids) {
        return new CreateManagementContactCommand(name, "02-1234-5678", null, null, ids);
    }

    private void assertBusinessFailure(Runnable operation, ErrorCode code) {
        assertThatThrownBy(operation::run)
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(code);
    }

    @TestConfiguration(proxyBeanMethods = false)
    @ComponentScan("com.landy.core.rental.contact")
    static class ContactConfiguration {
        @Bean
        @Primary
        Clock contactTestClock() {
            return Clock.fixed(NOW.atZone(SEOUL).toInstant(), SEOUL);
        }
    }
}

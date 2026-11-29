package com.landy.admin.infra.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.landy.admin.application.readmodel.AdminSignupDailyCount;
import com.landy.admin.application.readmodel.AdminTenantSearchFilter;
import com.landy.admin.application.readmodel.AdminTenantSearchRow;
import com.landy.admin.application.readmodel.AdminUserFcmTokenRow;
import com.landy.admin.application.readmodel.AdminUserTenantRow;
import com.landy.admin.domain.type.AdminBillingTiming;
import com.landy.admin.domain.type.AdminContractType;
import com.landy.admin.domain.type.AdminPlatform;
import com.landy.admin.domain.type.AdminRentChargeFrequency;
import com.landy.admin.fixture.AdminSharedPostgres;
import com.landy.admin.global.exception.AdminErrorCode;
import com.landy.admin.global.exception.AdminException;
import com.landy.admin.implementation.AdminTenantSearchReader;

/**
 * 사용자 상세 조회·가입 집계와 대리 로그인 refresh 저장 SQL을 실제 Flyway 스키마에서 검증한다. 페이지 합계는 Spring Data 파생
 * 쿼리와 같이 첫 페이지가 다 차지 않으면 count를 생략하고, 그 밖에는 count 결과를 쓴다.
 */
@Testcontainers(disabledWithoutDocker = true)
class AdminUserQueryRepositoryPostgresTest {

    private static final AdminSharedPostgres.Database POSTGRES = AdminSharedPostgres.newDatabase();

    private static final LocalDateTime SEEDED_AT = LocalDateTime.of(2026, 1, 1, 9, 0);
    private static final PageRequest FIRST_PAGE = PageRequest.of(0, 20, Sort.by(Sort.Direction.DESC, "fcmTokenId"));

    private static DriverManagerDataSource dataSource;
    private static JdbcTemplate jdbc;

    @BeforeAll
    static void migrate() {
        dataSource = new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        // CREATE INDEX CONCURRENTLY 마이그레이션이 schema-history 트랜잭션 잠금을 기다리지 않게 한다.
        Flyway.configure()
                .configuration(Map.of("flyway.postgresql.transactional.lock", "false"))
                .dataSource(dataSource)
                .locations("classpath:db/migration")
                .load()
                .migrate();
        jdbc = new JdbcTemplate(dataSource);
    }

    @Test
    void tenantPageReadsActiveTenantsWithStoredValuesAndRoomDisplayNames() {
        long userId = user();
        long roomId = room(userId, "101");
        long parkingRoomId = room(userId, null);
        long removedRoomId = room(userId, "102");
        jdbc.update("UPDATE rooms SET deleted_at = ? WHERE room_id = ?", SEEDED_AT, removedRoomId);
        long tenantId = tenant(userId, roomId, "ROOM", null, "2027-01-01", null);
        long parkingTenantId = tenant(userId, parkingRoomId, "PARKING", "12가3456", null, null);
        tenant(userId, roomId, "ROOM", null, null, SEEDED_AT);
        AdminTenantSearchReader reader = tenantSearchReader();

        Page<AdminTenantSearchRow> page = reader.search(tenantFilter(userId), PageRequest.of(0, 20));

        assertThat(page.getTotalElements()).isEqualTo(2);
        assertThat(page.getContent())
                .extracting(row -> row.tenant().tenantId())
                .containsExactly(parkingTenantId, tenantId);
        assertThat(page.getContent())
                .map(AdminTenantSearchRow::tenant)
                .filteredOn(row -> row.tenantId() == tenantId)
                .singleElement()
                .isEqualTo(new AdminUserTenantRow(
                        tenantId,
                        userId,
                        userId,
                        roomId,
                        "홍길동",
                        "010-1234-5678",
                        500_000L,
                        50_000L,
                        10_000_000L,
                        5,
                        AdminBillingTiming.POSTPAID,
                        AdminRentChargeFrequency.MONTHLY,
                        LocalDate.of(2026, 1, 1),
                        LocalDate.of(2027, 1, 1),
                        true,
                        AdminContractType.ROOM,
                        false,
                        null));
        assertThat(page.getContent())
                .extracting(row -> row.tenant().tenantId(), AdminTenantSearchRow::roomNumber)
                .containsExactly(tuple(parkingTenantId, "주차"), tuple(tenantId, "101"));
        assertThat(page.getContent().getFirst().tenant())
                .extracting(
                        AdminUserTenantRow::contractType,
                        AdminUserTenantRow::parkingEnabled,
                        AdminUserTenantRow::vehicleNumber)
                .containsExactly(AdminContractType.PARKING, true, "12가3456");

        tenant(userId, removedRoomId, "ROOM", null, null, null);
        assertThatThrownBy(() -> reader.search(tenantFilter(userId), PageRequest.of(0, 20)))
                .isInstanceOf(AdminException.class)
                .extracting("errorCode")
                .isEqualTo(AdminErrorCode.INTERNAL_ERROR);
    }

    @Test
    void tenantSearchKeepsTheTotalAndRequestedPageAcrossFullPartialAndEmptyPages() {
        long userId = user();
        long[] tenantIds = new long[3];
        for (int index = 0; index < 3; index++) {
            tenantIds[index] = tenant(userId, room(userId, "20" + index), "ROOM", null, null, null);
        }
        AdminTenantSearchReader reader = tenantSearchReader();
        AdminTenantSearchFilter filter = tenantFilter(userId);

        Page<AdminTenantSearchRow> fullFirstPage = reader.search(filter, PageRequest.of(0, 2));
        Page<AdminTenantSearchRow> lastPage = reader.search(filter, PageRequest.of(1, 2));
        Page<AdminTenantSearchRow> beyond = reader.search(filter, PageRequest.of(5, 2));

        assertThat(fullFirstPage.getContent())
                .extracting(row -> row.tenant().tenantId())
                .containsExactly(tenantIds[2], tenantIds[1]);
        assertThat(fullFirstPage.getTotalElements()).isEqualTo(3);
        assertThat(lastPage.getContent())
                .extracting(row -> row.tenant().tenantId())
                .containsExactly(tenantIds[0]);
        assertThat(lastPage.getTotalElements()).isEqualTo(3);
        assertThat(beyond.getContent()).isEmpty();
        assertThat(beyond.getTotalElements()).isEqualTo(3);
        assertThat(beyond.getNumber()).isEqualTo(5);
        assertThat(beyond.getSize()).isEqualTo(2);
    }

    @Test
    void fcmTokenPageReadsActiveTokensWithStoredTimestamps() {
        long userId = user();
        long androidId = token(userId, "ANDROID", null);
        long iosId = token(userId, "IOS", null);
        token(userId, "ANDROID", SEEDED_AT);
        AdminUserFcmTokenQueryRepository repository = new AdminUserFcmTokenQueryRepository(dataSource);

        Page<AdminUserFcmTokenRow> page = repository.findActiveByUserId(userId, FIRST_PAGE);
        Page<AdminUserFcmTokenRow> firstOfTwo = repository.findActiveByUserId(userId, PageRequest.of(0, 1));
        Page<AdminUserFcmTokenRow> secondOfTwo = repository.findActiveByUserId(userId, PageRequest.of(1, 1));

        assertThat(page.getTotalElements()).isEqualTo(2);
        assertThat(page.getContent())
                .extracting(AdminUserFcmTokenRow::fcmTokenId, AdminUserFcmTokenRow::platform)
                .containsExactly(tuple(iosId, AdminPlatform.IOS), tuple(androidId, AdminPlatform.ANDROID));
        assertThat(page.getContent()).allSatisfy(row -> {
            assertThat(row.userId()).isEqualTo(userId);
            assertThat(row.silentWakeupSubscribed()).isTrue();
            assertThat(row.createdAt()).isEqualTo(SEEDED_AT.plusNanos(123_456_000));
            assertThat(row.updatedAt()).isEqualTo(SEEDED_AT);
        });
        assertThat(firstOfTwo.getContent())
                .extracting(AdminUserFcmTokenRow::fcmTokenId)
                .containsExactly(iosId);
        assertThat(firstOfTwo.getTotalElements()).isEqualTo(2);
        assertThat(secondOfTwo.getContent())
                .extracting(AdminUserFcmTokenRow::fcmTokenId)
                .containsExactly(androidId);
        assertThat(secondOfTwo.getTotalElements()).isEqualTo(2);
    }

    @Test
    void fcmSqlSortKeepsOnlyActiveOwnedTokensAndSupportsUpdateTimestamp() {
        long owner = user();
        long otherOwner = user();
        long late = sortedToken(owner, SEEDED_AT.plusHours(2), SEEDED_AT, null);
        long early = sortedToken(owner, SEEDED_AT, SEEDED_AT.plusHours(2), null);
        long tied = sortedToken(owner, SEEDED_AT, SEEDED_AT.plusHours(2), null);
        sortedToken(otherOwner, SEEDED_AT.minusHours(2), SEEDED_AT, null);
        sortedToken(owner, SEEDED_AT.minusHours(2), SEEDED_AT, SEEDED_AT);
        var repository = new AdminUserFcmTokenQueryRepository(dataSource);
        var asc = new ArrayList<Long>();
        var desc = new ArrayList<Long>();
        for (int index = 0; index < 3; index++) {
            var first = repository.findActiveByUserId(owner, PageRequest.of(index, 1, Sort.by("createdAt")));
            var reverse = repository.findActiveByUserId(
                    owner, PageRequest.of(index, 1, Sort.by(Sort.Direction.DESC, "updatedAt")));
            assertThat(first.getTotalElements()).isEqualTo(3);
            assertThat(reverse.getTotalElements()).isEqualTo(3);
            asc.add(first.getContent().getFirst().fcmTokenId());
            desc.add(reverse.getContent().getFirst().fcmTokenId());
        }
        assertThat(asc).containsExactly(early, tied, late);
        assertThat(desc).containsExactly(tied, early, late);
        assertThatThrownBy(() -> repository.findActiveByUserId(owner, PageRequest.of(0, 20, Sort.by("userId"))))
                .isInstanceOf(AdminException.class)
                .extracting("errorCode")
                .isEqualTo(AdminErrorCode.QUERY_PARAM_INVALID);
    }

    @Test
    void userPlatformBatchDeduplicatesActiveTokensAndKeepsOnlyRequestedUsers() {
        long bothPlatforms = user();
        long androidOnly = user();
        long noTokens = user();
        long deletedTokensOnly = user();
        long outsidePage = user();
        token(bothPlatforms, "ANDROID", null);
        token(bothPlatforms, "ANDROID", null);
        token(bothPlatforms, "IOS", null);
        token(androidOnly, "ANDROID", null);
        token(androidOnly, "IOS", SEEDED_AT);
        token(deletedTokensOnly, "IOS", SEEDED_AT);
        token(outsidePage, "IOS", null);
        AdminUserFcmTokenQueryRepository repository = new AdminUserFcmTokenQueryRepository(dataSource);

        assertThat(repository.findActivePlatformsByUserIds(
                        List.of(bothPlatforms, androidOnly, noTokens, deletedTokensOnly)))
                .isEqualTo(Map.of(
                        bothPlatforms, List.of(AdminPlatform.ANDROID, AdminPlatform.IOS),
                        androidOnly, List.of(AdminPlatform.ANDROID)));
        assertThat(repository.findActivePlatformsByUserIds(List.of())).isEmpty();
    }

    @Test
    void refreshUpsertStoresPlainTokenAndReassignsOnlyTheActiveRowOfTheSameValue() {
        long userId = user();
        long otherUserId = user();
        String token = "refresh-" + UUID.randomUUID();
        AdminRefreshTokenRepository repository = new AdminRefreshTokenRepository(dataSource);
        LocalDateTime expiresAt = LocalDateTime.of(2026, 12, 1, 10, 30, 15);

        repository.upsertActiveToken(userId, token, expiresAt);
        repository.upsertActiveToken(otherUserId, token, expiresAt.plusDays(1));
        jdbc.update("UPDATE refresh_tokens SET deleted_at = ? WHERE token_value = ?", SEEDED_AT, token);
        repository.upsertActiveToken(userId, token, expiresAt);

        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT user_id, token_value, expires_at, created_at, updated_at, deleted_at FROM refresh_tokens"
                        + " WHERE token_value = ? ORDER BY refresh_token_id",
                token);
        assertThat(rows).hasSize(2);
        // 같은 값의 활성 행이 있으면 새 행 없이 소유자와 만료 시각만 바꾼다. 삭제된 행은 이력으로 남는다.
        assertThat(rows.get(0))
                .containsEntry("user_id", otherUserId)
                .containsEntry("expires_at", Timestamp.valueOf(expiresAt.plusDays(1)))
                .containsEntry("deleted_at", Timestamp.valueOf(SEEDED_AT));
        assertThat(rows.get(1))
                .containsEntry("user_id", userId)
                .containsEntry("token_value", token)
                .containsEntry("expires_at", Timestamp.valueOf(expiresAt))
                .containsEntry("deleted_at", null);
        assertThat(rows.get(1).get("created_at"))
                .isNotNull()
                .isEqualTo(rows.get(1).get("updated_at"));
    }

    private long user() {
        return jdbc.queryForObject("""
                INSERT INTO users (provider, email, user_status, notify_due, alimtalk_enabled, notify_overdue,
                                   notify_contract_expiry, created_at, updated_at)
                VALUES ('KAKAO', ?, 'VERIFIED', TRUE, TRUE, TRUE, TRUE, ?, ?) RETURNING user_id
                """, Long.class, UUID.randomUUID() + "@example.com", SEEDED_AT, SEEDED_AT);
    }

    @Test
    void signupCountsUseHalfOpenSeoulDatesAndKeepAllAccountsAfterLifecycleChanges() {
        LocalDateTime start = LocalDateTime.of(2040, 2, 20, 0, 0);
        LocalDateTime endExclusive = LocalDateTime.of(2040, 2, 27, 0, 0);
        List<Long> signupIds = new ArrayList<>();
        AdminSignupQueryRepository repository = new AdminSignupQueryRepository(dataSource);
        try {
            signupIds.add(signup(start.minusNanos(1_000), "KAKAO", "VERIFIED", "USER", null));
            long draft = signup(start, "APPLE", "DRAFT", "USER", null);
            signupIds.add(draft);
            long user = signup(start.plusHours(9), "GOOGLE", "VERIFIED", "USER", null);
            signupIds.add(user);
            signupIds.add(signup(start.plusDays(2), "KAKAO", "ONBOARDED", "ADMIN", null));
            signupIds.add(signup(start.plusDays(2).plusHours(1), "APPLE", "VERIFIED", "USER", start.plusDays(3)));
            signupIds.add(signup(endExclusive.minusNanos(1_000), "GOOGLE", "ONBOARDED", "USER", null));
            signupIds.add(signup(endExclusive, "KAKAO", "VERIFIED", "USER", null));

            List<AdminSignupDailyCount> before = repository.findDailyCounts(start, endExclusive);

            assertThat(before)
                    .containsExactly(
                            new AdminSignupDailyCount(LocalDate.of(2040, 2, 20), 2),
                            new AdminSignupDailyCount(LocalDate.of(2040, 2, 22), 2),
                            new AdminSignupDailyCount(LocalDate.of(2040, 2, 26), 1));
            assertThat(repository.findDailyCounts(start.plusDays(1), start.plusDays(2)))
                    .isEmpty();

            jdbc.update("UPDATE users SET user_status = 'ONBOARDED' WHERE user_id = ?", draft);
            jdbc.update("UPDATE users SET role = 'ADMIN', deleted_at = ? WHERE user_id = ?", endExclusive, user);

            assertThat(repository.findDailyCounts(start, endExclusive)).isEqualTo(before);
        } finally {
            signupIds.forEach(userId -> jdbc.update("DELETE FROM users WHERE user_id = ?", userId));
        }
    }

    private long signup(LocalDateTime createdAt, String provider, String status, String role, LocalDateTime deletedAt) {
        return jdbc.queryForObject(
                """
                INSERT INTO users (provider, email, user_status, role, notify_due, alimtalk_enabled, notify_overdue,
                                   notify_contract_expiry, created_at, updated_at, deleted_at)
                VALUES (?, ?, ?, ?, TRUE, TRUE, TRUE, TRUE, ?, ?, ?) RETURNING user_id
                """,
                Long.class,
                provider,
                UUID.randomUUID() + "@example.com",
                status,
                role,
                createdAt,
                createdAt,
                deletedAt);
    }

    private AdminTenantSearchReader tenantSearchReader() {
        return new AdminTenantSearchReader(new AdminUserTenantQueryRepository(dataSource), Clock.systemUTC());
    }

    private AdminTenantSearchFilter tenantFilter(long userId) {
        return new AdminTenantSearchFilter(userId, null, null, null, null, null, null, null, null);
    }

    private long room(long userId, String name) {
        return jdbc.queryForObject("""
                INSERT INTO rooms (user_id, property_id, name, created_at, updated_at) VALUES (?, ?, ?, ?, ?)
                RETURNING room_id
                """, Long.class, userId, userId, name, SEEDED_AT, SEEDED_AT);
    }

    private long tenant(
            long userId, long roomId, String contractType, String vehicle, String endDate, LocalDateTime deletedAt) {
        return jdbc.queryForObject(
                """
                INSERT INTO tenants (user_id, property_id, room_id, contract_type, parking_enabled, vehicle_number, name,
                                     phone, rent_price, maintenance_fee, deposit_amount, payment_day, billing_timing,
                                     start_date, end_date, notify_enabled, created_at, updated_at, deleted_at)
                VALUES (?, ?, ?, ?, ?, ?, '홍길동', '010-1234-5678', 500000, 50000, 10000000, 5, 'POSTPAID',
                        DATE '2026-01-01', ?, TRUE, ?, ?, ?)
                RETURNING tenant_id
                """,
                Long.class,
                userId,
                userId,
                roomId,
                contractType,
                vehicle != null,
                vehicle,
                endDate == null ? null : LocalDate.parse(endDate),
                SEEDED_AT,
                SEEDED_AT,
                deletedAt);
    }

    private long sortedToken(long user, LocalDateTime created, LocalDateTime updated, LocalDateTime deleted) {
        return jdbc.queryForObject(
                """
                INSERT INTO fcm_tokens(user_id, value, platform, silent_wakeup_subscribed, created_at, updated_at, deleted_at)
                VALUES (?, ?, 'ANDROID', FALSE, ?, ?, ?) RETURNING fcm_token_id
                """,
                Long.class,
                user,
                UUID.randomUUID().toString(),
                Timestamp.valueOf(created),
                Timestamp.valueOf(updated),
                deleted == null ? null : Timestamp.valueOf(deleted));
    }

    private long token(long userId, String platform, LocalDateTime deletedAt) {
        return jdbc.queryForObject(
                """
                INSERT INTO fcm_tokens (user_id, value, platform, silent_wakeup_subscribed, created_at, updated_at,
                                        deleted_at)
                VALUES (?, ?, ?, TRUE, ?, ?, ?) RETURNING fcm_token_id
                """,
                Long.class,
                userId,
                UUID.randomUUID().toString(),
                platform,
                SEEDED_AT.plusNanos(123_456_000),
                SEEDED_AT,
                deletedAt);
    }
}

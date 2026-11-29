package com.landy.admin.presentation;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.landy.admin.AdminApplication;
import com.landy.admin.fixture.AdminFirebaseTestConfiguration;
import com.landy.admin.fixture.AdminRentalFixture;
import com.landy.admin.fixture.AdminRentalFixture.TenantRow;
import com.landy.admin.fixture.AdminSharedPostgres;
import com.landy.admin.global.auth.AdminJwtCodec;
import com.landy.admin.global.config.AdminClockConfig;

/** 실제 PostgreSQL에서 HTTP 검색·관계 원문 식별정보·filtered count·기존 날짜 계약을 함께 검증한다. */
@Testcontainers(disabledWithoutDocker = true)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@SpringBootTest(
        classes = AdminApplication.class,
        properties = {"spring.flyway.enabled=true", "spring.jpa.hibernate.ddl-auto=validate"})
@Import(AdminFirebaseTestConfiguration.class)
@Transactional
class AdminDataSearchPostgresTest {

    static final AdminSharedPostgres.Database POSTGRES = AdminSharedPostgres.newDatabase();

    private static final LocalDate TODAY = LocalDate.of(2026, 10, 5);
    private static final LocalDateTime DELETED_AT = TODAY.atStartOfDay();
    private static final LocalDate AUGUST = LocalDate.of(2026, 8, 1);

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private AdminJwtCodec adminJwtCodec;

    @TestBean(name = AdminClockConfig.ADMIN_CLOCK, methodName = "fixedClock")
    private Clock adminClock;

    private MockMvc mvc;
    private AdminRentalFixture fixture;
    private String bearer;
    private long owner;

    static Clock fixedClock() {
        return Clock.fixed(Instant.parse("2026-10-04T15:00:00Z"), ZoneId.of("Asia/Seoul"));
    }

    @DynamicPropertySource
    static void postgres(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
    }

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).build();
        fixture = new AdminRentalFixture(jdbc);
        long admin = fixture.admin();
        bearer = "Bearer " + adminJwtCodec.issue(admin).accessToken();
        owner = fixture.user();
        userContact(owner, "Find_%!@example.com", "010 (1234)-5678");
    }

    @Test
    void userSearchReturnsFullEmailAndPhoneWithNormalizedSearchAndFilteredPages() throws Exception {
        long other = fixture.user();
        userContact(other, "findAa@example.com", "01088888888");
        long deleted = fixture.user();
        userContact(deleted, "find_%!@example.com", "01012345678");
        deleteRow("users", "user_id", deleted);

        for (String keyword : new String[] {"_%!", "01012345678", " 010-1234-5678 "}) {
            mvc.perform(request("/v1/admin/users", "keyword", keyword))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.totalElements").value(1))
                    .andExpect(jsonPath("$.users[0].userId").value(owner))
                    .andExpect(jsonPath("$.users[0].email").value("Find_%!@example.com"))
                    .andExpect(jsonPath("$.users[0].phone").value("010 (1234)-5678"));
        }
        mvc.perform(request("/v1/admin/users", "keyword", " FIND ", "size", "1", "page", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(2))
                .andExpect(jsonPath("$.page").value(0))
                .andExpect(jsonPath("$.users[0].userId").value(other));
        mvc.perform(request("/v1/admin/users", "keyword", "find", "size", "1", "page", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(2))
                .andExpect(jsonPath("$.page").value(1))
                .andExpect(jsonPath("$.users[0].userId").value(owner));
        mvc.perform(request("/v1/admin/users", "userId", String.valueOf(owner), "keyword", "find", "role", "ADMIN"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(0));
        mvc.perform(request("/v1/admin/users", "userId", String.valueOf(owner), "keyword", "find", "provider", "KAKAO"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1));
        // 다른 이메일·전화번호에 우연히 포함되지 않는 ID도 keyword의 정확 ID 분기로 조회된다.
        jdbc.sql("UPDATE users SET user_id = 900000009 WHERE user_id = :id")
                .param("id", owner)
                .update();
        mvc.perform(request("/v1/admin/users", "keyword", "900000009"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.users[0].userId").value(900000009));
    }

    @Test
    void accountStateFiltersWithdrawalBeforePaginationWithoutChangingOnboardingOrIdentitySearch() throws Exception {
        userContact(owner, "State_%!-active@example.com", "010 (4321)-8765");
        long firstWithdrawn = fixture.user();
        userContact(firstWithdrawn, "state_%!-first@example.com", "010-4321-8765");
        long lastWithdrawn = fixture.user();
        userContact(lastWithdrawn, "STATE_%!-last@example.com", "01043218765");
        deleteRow("users", "user_id", firstWithdrawn);
        deleteRow("users", "user_id", lastWithdrawn);
        jdbc.sql("UPDATE users SET user_id = 900000009 WHERE user_id = :id")
                .param("id", lastWithdrawn)
                .update();
        lastWithdrawn = 900000009L;
        long unrelated = fixture.user();
        userContact(unrelated, "stateAa@example.com", "01099999999");

        // 기존 호출은 탈퇴 행을 제외하고, 계정 상태는 가입 상태를 덮어쓰지 않는다.
        for (String keyword : new String[] {"_%!", " 010-4321-8765 "}) {
            mvc.perform(request("/v1/admin/users", "keyword", keyword))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.totalElements").value(1))
                    .andExpect(jsonPath("$.users[0].userId").value(owner))
                    .andExpect(jsonPath("$.users[0].status").value("VERIFIED"))
                    .andExpect(jsonPath("$.users[0].deletedAt").doesNotExist());
            mvc.perform(request("/v1/admin/users", "keyword", keyword, "accountState", "WITHDRAWN"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.totalElements").value(2))
                    .andExpect(jsonPath("$.users[0].userId").value(lastWithdrawn))
                    .andExpect(jsonPath("$.users[0].email").value("STATE_%!-last@example.com"))
                    .andExpect(jsonPath("$.users[0].phone").value("01043218765"))
                    .andExpect(jsonPath("$.users[0].status").value("VERIFIED"))
                    .andExpect(jsonPath("$.users[0].deletedAt")
                            .value(DateTimeFormatter.ISO_LOCAL_DATE_TIME.format(DELETED_AT)));
        }

        long[] newestFirst = {lastWithdrawn, firstWithdrawn, owner};
        for (int index = 0; index < newestFirst.length; index++) {
            mvc.perform(request(
                            "/v1/admin/users",
                            "keyword",
                            "_%!",
                            "accountState",
                            "ALL",
                            "size",
                            "1",
                            "page",
                            String.valueOf(index + 1)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.totalElements").value(3))
                    .andExpect(jsonPath("$.page").value(index))
                    .andExpect(jsonPath("$.users.length()").value(1))
                    .andExpect(jsonPath("$.users[0].userId").value(newestFirst[index]));
        }
        mvc.perform(request(
                        "/v1/admin/users",
                        "keyword",
                        "_%!",
                        "accountState",
                        "WITHDRAWN",
                        "size",
                        "1",
                        "page",
                        "2",
                        "provider",
                        "KAKAO",
                        "status",
                        "VERIFIED",
                        "role",
                        "USER"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(2))
                .andExpect(jsonPath("$.page").value(1))
                .andExpect(jsonPath("$.users[0].userId").value(firstWithdrawn));

        for (String accountState : new String[] {"ALL", "WITHDRAWN"}) {
            mvc.perform(request(
                            "/v1/admin/users",
                            "userId",
                            String.valueOf(firstWithdrawn),
                            "keyword",
                            "_%!",
                            "accountState",
                            accountState))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.totalElements").value(1))
                    .andExpect(jsonPath("$.users[0].userId").value(firstWithdrawn));
            mvc.perform(request(
                            "/v1/admin/users", "keyword", String.valueOf(lastWithdrawn), "accountState", accountState))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.users[0].userId").value(lastWithdrawn));
        }
        mvc.perform(request("/v1/admin/users", "userId", String.valueOf(firstWithdrawn), "accountState", "ACTIVE"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(0));
        for (String[] conflictingFilter :
                new String[][] {{"provider", "GOOGLE"}, {"status", "DRAFT"}, {"role", "ADMIN"}}) {
            mvc.perform(request(
                            "/v1/admin/users",
                            "keyword",
                            "_%!",
                            "accountState",
                            "WITHDRAWN",
                            conflictingFilter[0],
                            conflictingFilter[1]))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.totalElements").value(0));
        }
    }

    @Test
    void unknownAccountStateIsRejectedAsInvalidQueryParameter() throws Exception {
        mvc.perform(request("/v1/admin/users", "accountState", "DELETED"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value("/problems/query-param-invalid"));
    }

    @Test
    void userSortingOrdersFilteredAccountsBeforePaginationWithoutChangingWithdrawalScope() throws Exception {
        long second = fixture.user();
        long third = fixture.user();
        long fourth = fixture.user();
        for (long userId : new long[] {owner, second, third, fourth}) {
            userContact(userId, "sort-user-" + userId + "@example.com", String.format(Locale.ROOT, "010%08d", userId));
        }
        // ID 순서와 생성 시각 순서를 엇갈리게 하고 같은 시각의 두 행도 페이지를 나눠 검증한다.
        createdAt("users", "user_id", owner, TODAY.atStartOfDay());
        createdAt("users", "user_id", second, TODAY.minusDays(2).atStartOfDay());
        createdAt("users", "user_id", third, TODAY.minusDays(1).atStartOfDay());
        createdAt("users", "user_id", fourth, TODAY.minusDays(1).atStartOfDay());
        deleteRow("users", "user_id", second);
        deleteRow("users", "user_id", fourth);
        long unrelated = fixture.user();
        userContact(unrelated, "different-user@example.com", String.format(Locale.ROOT, "010%08d", unrelated));

        String[] filters = {
            "keyword", "sort-user", "accountState", "ALL", "provider", "KAKAO", "status", "VERIFIED", "role", "USER"
        };
        assertSortedPages(
                "/v1/admin/users", "users", "userId", "userId,asc", new long[] {owner, second, third, fourth}, filters);
        assertSortedPages(
                "/v1/admin/users",
                "users",
                "userId",
                "userId,desc",
                new long[] {fourth, third, second, owner},
                filters);
        assertSortedPages(
                "/v1/admin/users",
                "users",
                "userId",
                "createdAt,asc",
                new long[] {second, third, fourth, owner},
                filters);
        assertSortedPages(
                "/v1/admin/users",
                "users",
                "userId",
                "createdAt,desc",
                new long[] {owner, fourth, third, second},
                filters);
        assertSortedPages(
                "/v1/admin/users",
                "users",
                "userId",
                "createdAt,asc",
                new long[] {second, fourth},
                "keyword",
                "sort-user",
                "accountState",
                "WITHDRAWN");
        assertSortedPages(
                "/v1/admin/users",
                "users",
                "userId",
                "createdAt,desc",
                new long[] {fourth, second},
                "keyword",
                "sort-user",
                "accountState",
                "WITHDRAWN");
        assertSortedPages(
                "/v1/admin/users", "users", "userId", null, new long[] {third, owner}, "keyword", "sort-user");
    }

    @Test
    void propertySortingKeepsOwnerAndKeywordFiltersBeforeStablePagination() throws Exception {
        long first = fixture.property(owner, "sort-property 첫 건물", null);
        long second = fixture.property(owner, "sort-property 둘째 건물", null);
        long third = fixture.property(owner, "sort-property 셋째 건물", null);
        long fourth = fixture.property(owner, "sort-property 넷째 건물", null);
        createdAt("properties", "property_id", first, TODAY.atStartOfDay());
        createdAt("properties", "property_id", second, TODAY.minusDays(2).atStartOfDay());
        createdAt("properties", "property_id", third, TODAY.minusDays(1).atStartOfDay());
        createdAt("properties", "property_id", fourth, TODAY.minusDays(1).atStartOfDay());
        fixture.property(owner, "다른 검색어 건물", null);
        fixture.property(fixture.user(), "sort-property 다른 임대인", null);

        String[] filters = {"userId", String.valueOf(owner), "keyword", "sort-property"};
        assertSortedPages(
                "/v1/admin/properties",
                "properties",
                "propertyId",
                "propertyId,asc",
                new long[] {first, second, third, fourth},
                filters);
        assertSortedPages(
                "/v1/admin/properties",
                "properties",
                "propertyId",
                "propertyId,desc",
                new long[] {fourth, third, second, first},
                filters);
        assertSortedPages(
                "/v1/admin/properties",
                "properties",
                "propertyId",
                "createdAt,asc",
                new long[] {second, third, fourth, first},
                filters);
        assertSortedPages(
                "/v1/admin/properties",
                "properties",
                "propertyId",
                "createdAt,desc",
                new long[] {first, fourth, third, second},
                filters);
    }

    @Test
    void tenantSortingUsesTheSameStableOrderAcrossGlobalUserAndPropertyPages() throws Exception {
        long building = fixture.property(owner, "정렬 대상 건물", null);
        long first = tenant(building, "sort-A", "sort-tenant 첫 계약", "01012345678", TODAY, null, false);
        long second = tenant(building, "sort-B", "sort-tenant 둘째 계약", "01012345678", TODAY, null, false);
        long third = tenant(building, "sort-C", "sort-tenant 셋째 계약", "01012345678", TODAY, null, false);
        long fourth = tenant(building, "sort-D", "sort-tenant 넷째 계약", "01012345678", TODAY, null, false);
        createdAt("tenants", "tenant_id", first, TODAY.atStartOfDay());
        createdAt("tenants", "tenant_id", second, TODAY.minusDays(2).atStartOfDay());
        createdAt("tenants", "tenant_id", third, TODAY.minusDays(1).atStartOfDay());
        createdAt("tenants", "tenant_id", fourth, TODAY.minusDays(1).atStartOfDay());
        tenant(building, "different", "다른 검색어 계약", "01012345678", TODAY, null, false);
        long otherBuilding = fixture.property(owner, "다른 건물", null);
        tenant(otherBuilding, "other", "sort-tenant 다른 건물 계약", "01012345678", TODAY, null, false);
        long otherOwner = fixture.user();
        long otherOwnerBuilding = fixture.property(otherOwner, "다른 임대인 건물", null);
        fixture.tenant(
                new TenantRow(otherOwner, otherOwnerBuilding, fixture.room(otherOwner, otherOwnerBuilding, "other"))
                        .name("sort-tenant 다른 임대인 계약")
                        .period(TODAY, null));

        String[] filters = {
            "userId",
            String.valueOf(owner),
            "propertyId",
            String.valueOf(building),
            "keyword",
            "sort-tenant",
            "contractType",
            "ROOM",
            "contractStatus",
            "ACTIVE",
            "notifyEnabled",
            "true"
        };
        assertSortedPages(
                "/v1/admin/tenants",
                "tenants",
                "tenantId",
                "tenantId,asc",
                new long[] {first, second, third, fourth},
                filters);
        assertSortedPages(
                "/v1/admin/tenants",
                "tenants",
                "tenantId",
                "tenantId,desc",
                new long[] {fourth, third, second, first},
                filters);
        for (String path : new String[] {
            "/v1/admin/tenants",
            "/v1/admin/users/" + owner + "/tenants",
            "/v1/admin/properties/" + building + "/tenants"
        }) {
            assertSortedPages(
                    path, "tenants", "tenantId", "createdAt,asc", new long[] {second, third, fourth, first}, filters);
            assertSortedPages(
                    path, "tenants", "tenantId", "createdAt,desc", new long[] {first, fourth, third, second}, filters);
        }
    }

    @Test
    void unsupportedSortPropertiesAreRejectedAcrossAllSortableListScopes() throws Exception {
        long building = fixture.property(owner, "정렬 검증 건물", null);
        for (String path : new String[] {
            "/v1/admin/users",
            "/v1/admin/properties",
            "/v1/admin/tenants",
            "/v1/admin/users/" + owner + "/tenants",
            "/v1/admin/properties/" + building + "/tenants"
        }) {
            mvc.perform(request(path, "sort", "name,asc"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.type").value("/problems/query-param-invalid"));
        }
    }

    @Test
    void userListReturnsDistinctRegisteredPlatformsWithoutMultiplyingUsersOrChangingFilteredPages() throws Exception {
        userContact(owner, "fcm-platform-both@example.com", "01011112222");
        token(owner, "ANDROID", false);
        token(owner, "ANDROID", true);
        token(owner, "IOS", true);
        long androidOnly = fixture.user();
        userContact(androidOnly, "fcm-platform-android@example.com", "01022223333");
        token(androidOnly, "ANDROID", false);
        long removedIos = token(androidOnly, "IOS", true);
        deleteRow("fcm_tokens", "fcm_token_id", removedIos);
        long noTokens = fixture.user();
        userContact(noTokens, "fcm-platform-empty@example.com", "01033334444");
        long deletedUser = fixture.user();
        userContact(deletedUser, "fcm-platform-deleted@example.com", "01044445555");
        token(deletedUser, "IOS", true);
        deleteRow("users", "user_id", deletedUser);
        token(fixture.user(), "IOS", true);

        mvc.perform(request("/v1/admin/users", "keyword", "fcm-platform", "size", "1", "page", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(3))
                .andExpect(jsonPath("$.users.length()").value(1))
                .andExpect(jsonPath("$.users[0].userId").value(noTokens))
                .andExpect(jsonPath("$.users[0].fcmPlatforms").isArray())
                .andExpect(jsonPath("$.users[0].fcmPlatforms").isEmpty());
        mvc.perform(request("/v1/admin/users", "keyword", "fcm-platform", "size", "1", "page", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(3))
                .andExpect(jsonPath("$.users.length()").value(1))
                .andExpect(jsonPath("$.users[0].userId").value(androidOnly))
                .andExpect(jsonPath("$.users[0].fcmPlatforms.length()").value(1))
                .andExpect(jsonPath("$.users[0].fcmPlatforms[0]").value("ANDROID"));
        mvc.perform(request("/v1/admin/users", "keyword", "fcm-platform", "size", "1", "page", "3"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(3))
                .andExpect(jsonPath("$.page").value(2))
                .andExpect(jsonPath("$.users.length()").value(1))
                .andExpect(jsonPath("$.users[0].userId").value(owner))
                .andExpect(jsonPath("$.users[0].fcmPlatforms.length()").value(2))
                .andExpect(jsonPath("$.users[0].fcmPlatforms[0]").value("ANDROID"))
                .andExpect(jsonPath("$.users[0].fcmPlatforms[1]").value("IOS"));
        mvc.perform(request("/v1/admin/users", "keyword", "fcm-platform", "size", "1", "page", "4"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(3))
                .andExpect(jsonPath("$.users").isEmpty());
    }

    @Test
    void propertySearchEscapesWildcardsAndCombinesOwnerAndExactBuildingWithStableFilteredCounts() throws Exception {
        long first = fixture.property(owner, "서울_%! 건물", "강남 주소");
        long second = fixture.property(owner, "서울 일반 건물", "다른 주소");
        long deleted = fixture.property(owner, "서울_%! 삭제", null);
        deleteRow("properties", "property_id", deleted);
        fixture.property(fixture.user(), "서울_%! 다른 임대인", null);

        mvc.perform(request("/v1/admin/properties", "userId", String.valueOf(owner), "keyword", "_%!"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.properties[0].propertyId").value(first))
                .andExpect(jsonPath("$.properties[0].userEmail").value("Find_%!@example.com"));
        mvc.perform(request("/v1/admin/properties", "userId", String.valueOf(owner), "keyword", "서울", "size", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(2))
                .andExpect(jsonPath("$.properties[0].propertyId").value(second));
        mvc.perform(request(
                        "/v1/admin/properties",
                        "userId",
                        String.valueOf(owner),
                        "keyword",
                        "서울",
                        "size",
                        "1",
                        "page",
                        "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(2))
                .andExpect(jsonPath("$.properties[0].propertyId").value(first));
        mvc.perform(request("/v1/admin/properties", "propertyId", String.valueOf(first), "keyword", "강남"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1));
        mvc.perform(request("/v1/admin/properties", "propertyId", String.valueOf(first), "userId", "900000008"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(0));
    }

    @Test
    void tenantNamePhoneAndRoomSearchHaveTheSameScopeAndFullContextAcrossAllThreeLists() throws Exception {
        long building = fixture.property(owner, "대상 건물", null);
        long room = fixture.room(owner, building, "상가_A");
        // 같은 건물·호실 이름은 한 room을 재사용하고, 이전 계약을 삭제한 뒤 새 계약을 등록한다.
        long deleted = fixture.tenant(new TenantRow(owner, building, room)
                .name("특별_%!")
                .phone("01023456789")
                .period(TODAY, null));
        deleteRow("tenants", "tenant_id", deleted);
        long matching = fixture.tenant(new TenantRow(owner, building, room)
                .name("특별_%!")
                .phone("010 (2345)-6789")
                .period(TODAY, TODAY));
        long otherOwner = fixture.user();
        long otherBuilding = fixture.property(otherOwner, "다른 건물", null);
        fixture.tenant(new TenantRow(otherOwner, otherBuilding, fixture.room(otherOwner, otherBuilding, "상가_A"))
                .name("특별_%!")
                .phone("01023456789"));

        for (String keyword : new String[] {"_%!", "010-2345-6789", "상가_a"}) {
            mvc.perform(request("/v1/admin/tenants", "userId", String.valueOf(owner), "keyword", keyword))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.totalElements").value(1))
                    .andExpect(jsonPath("$.tenants[0].tenantId").value(matching))
                    .andExpect(jsonPath("$.tenants[0].phone").value("010 (2345)-6789"))
                    .andExpect(jsonPath("$.tenants[0].propertyName").value("대상 건물"))
                    .andExpect(jsonPath("$.tenants[0].userEmail").value("Find_%!@example.com"));
        }
        // 공통 검색 해석은 전역 목록에서 모두 확인하고, 하위 목록은 자기 범위와 옵션 전달을 대표 입력으로 확인한다.
        mvc.perform(request(
                        "/v1/admin/users/" + owner + "/tenants",
                        "keyword",
                        "010-2345-6789",
                        "propertyId",
                        String.valueOf(building),
                        "contractType",
                        "ROOM",
                        "contractStatus",
                        "ACTIVE"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.tenants[0].tenantId").value(matching))
                .andExpect(jsonPath("$.tenants[0].propertyName").value("대상 건물"));
        mvc.perform(request(
                        "/v1/admin/properties/" + building + "/tenants", "keyword", "상가_a", "notifyEnabled", "true"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.tenants[0].tenantId").value(matching));
        mvc.perform(request(
                        "/v1/admin/users/" + owner + "/tenants",
                        "tenantId",
                        String.valueOf(matching),
                        "propertyId",
                        String.valueOf(otherBuilding)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(0));
        jdbc.sql("UPDATE tenants SET tenant_id = 900000009 WHERE tenant_id = :id")
                .param("id", matching)
                .update();
        mvc.perform(request("/v1/admin/tenants", "keyword", "900000009"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.tenants[0].tenantId").value(900000009));
    }

    @Test
    void tenantDetailIncludesCurrentBuildingAndOwnerButDoesNotExposeDeletedRelatedContacts() throws Exception {
        long building = fixture.property(owner, "현재 건물", "서울시 강남구 현재로 10");
        long contract = fixture.tenant(new TenantRow(owner, building, fixture.room(owner, building, "101"))
                .name("현재 임차인")
                .phone("01012345678"));
        mvc.perform(request("/v1/admin/tenants/" + contract))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.propertyName").value("현재 건물"))
                .andExpect(jsonPath("$.propertyAddress").value("서울시 강남구 현재로 10"))
                .andExpect(jsonPath("$.userEmail").value("Find_%!@example.com"))
                .andExpect(jsonPath("$.userPhone").value("010 (1234)-5678"))
                .andExpect(jsonPath("$.phone").value("01012345678"));
        deleteRow("properties", "property_id", building);
        mvc.perform(request("/v1/admin/tenants/" + contract))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.propertyName").doesNotExist())
                .andExpect(jsonPath("$.propertyAddress").doesNotExist())
                .andExpect(jsonPath("$.userEmail").value("Find_%!@example.com"))
                .andExpect(jsonPath("$.userPhone").value("010 (1234)-5678"));
        deleteRow("users", "user_id", owner);
        mvc.perform(request("/v1/admin/tenants/" + contract))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.propertyId").value(building))
                .andExpect(jsonPath("$.userId").value(owner))
                .andExpect(jsonPath("$.name").value("현재 임차인"))
                .andExpect(jsonPath("$.roomNumber").value("101"))
                .andExpect(jsonPath("$.propertyName").doesNotExist())
                .andExpect(jsonPath("$.propertyAddress").doesNotExist())
                .andExpect(jsonPath("$.userEmail").doesNotExist())
                .andExpect(jsonPath("$.userPhone").doesNotExist());
        deleteRow("tenants", "tenant_id", contract);
        mvc.perform(request("/v1/admin/tenants/" + contract)).andExpect(status().isNotFound());
    }

    @Test
    void contractStatusIncludesTodayAndOpenEndsAndItsCountMatchesEveryFilteredPage() throws Exception {
        long building = fixture.property(owner, "기간 건물", null);
        long activeAtBoundary = tenant(building, "A", "기간 첫 계약", "01088888888", TODAY, TODAY, false);
        long activeOpenEnd = tenant(building, "B", "기간 열린 계약", "01088888888", TODAY.minusDays(1), null, false);
        tenant(building, "C", "기간 예정", "01088888888", TODAY.plusDays(1), TODAY.plusYears(1), true);
        tenant(building, "D", "기간 종료", "01088888888", TODAY.minusYears(1), TODAY.minusDays(1), false);
        long deleted = tenant(building, "E", "기간 삭제", "01088888888", TODAY, null, false);
        deleteRow("tenants", "tenant_id", deleted);

        for (String path : new String[] {
            "/v1/admin/tenants",
            "/v1/admin/users/" + owner + "/tenants",
            "/v1/admin/properties/" + building + "/tenants"
        }) {
            if (path.equals("/v1/admin/tenants")) {
                mvc.perform(request(
                                path,
                                "userId",
                                String.valueOf(owner),
                                "keyword",
                                "기간",
                                "contractStatus",
                                "ACTIVE",
                                "size",
                                "1"))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.totalElements").value(2))
                        .andExpect(jsonPath("$.tenants[0].tenantId").value(activeOpenEnd));
            }
            mvc.perform(request(
                            path,
                            "userId",
                            String.valueOf(owner),
                            "keyword",
                            "기간",
                            "contractStatus",
                            "ACTIVE",
                            "size",
                            "1",
                            "page",
                            "2"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.totalElements").value(2))
                    .andExpect(jsonPath("$.tenants[0].tenantId").value(activeAtBoundary));
        }
        mvc.perform(request(
                        "/v1/admin/tenants",
                        "userId",
                        String.valueOf(owner),
                        "contractStatus",
                        "UPCOMING",
                        "contractType",
                        "PARKING"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.tenants[0].contractType").value("PARKING"));
        mvc.perform(request("/v1/admin/tenants", "userId", String.valueOf(owner), "contractStatus", "ENDED"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1));
        mvc.perform(request(
                        "/v1/admin/tenants",
                        "tenantId",
                        String.valueOf(activeAtBoundary),
                        "startDate",
                        TODAY.toString(),
                        "endDate",
                        TODAY.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1));
        mvc.perform(request(
                        "/v1/admin/tenants",
                        "userId",
                        String.valueOf(owner),
                        "contractStatus",
                        "ACTIVE",
                        "page",
                        "10",
                        "size",
                        "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(2))
                .andExpect(jsonPath("$.tenants").isEmpty());
    }

    @Test
    void fcmSearchKeepsFalseSubscriptionsAndUserScopeAndCountsOnlyMatchingActiveTokens() throws Exception {
        long first = token(owner, "ANDROID", false);
        long second = token(owner, "ANDROID", false);
        token(owner, "ANDROID", true);
        token(owner, "IOS", false);
        long deleted = token(owner, "ANDROID", false);
        deleteRow("fcm_tokens", "fcm_token_id", deleted);
        long foreign = token(fixture.user(), "ANDROID", false);

        mvc.perform(request(
                        "/v1/admin/users/" + owner + "/fcm-tokens",
                        "platform",
                        "ANDROID",
                        "silentWakeupSubscribed",
                        "false",
                        "size",
                        "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(2))
                .andExpect(jsonPath("$.fcmTokens[0].fcmTokenId").value(second))
                .andExpect(jsonPath("$.fcmTokens[0].value").value("secret-reg..."));
        mvc.perform(request(
                        "/v1/admin/users/" + owner + "/fcm-tokens",
                        "platform",
                        "ANDROID",
                        "silentWakeupSubscribed",
                        "false",
                        "size",
                        "1",
                        "page",
                        "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(2))
                .andExpect(jsonPath("$.fcmTokens[0].fcmTokenId").value(first));
        mvc.perform(request(
                        "/v1/admin/users/" + owner + "/fcm-tokens",
                        "fcmTokenId",
                        String.valueOf(first),
                        "silentWakeupSubscribed",
                        "false"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1));
        mvc.perform(request("/v1/admin/users/" + owner + "/fcm-tokens", "fcmTokenId", String.valueOf(foreign)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(0));
    }

    @Test
    void paymentSearchSeparatesBillingMonthFromPaidDateAndRetainsDeletedTenantHistoryWithoutItsDisplayInformation()
            throws Exception {
        long building = fixture.property(owner, "납부 건물", null);
        long active = tenant(building, "납부101", "납부 대상", "01088888888", TODAY, null, false);
        long deletedTenant = tenant(building, "삭제102", "삭제된 이름", "01088888888", TODAY, null, false);
        long first = fixture.payment(owner, active, AUGUST, TODAY, 500000, "MANUAL", null);
        long preserved = fixture.payment(owner, deletedTenant, AUGUST, TODAY, 500000, "MANUAL", null);
        fixture.payment(owner, active, LocalDate.of(2026, 9, 1), TODAY, 500000, "MANUAL", null);
        // 모든 출처의 활성 납부는 임차인·청구월당 한 건이므로 다른 청구월의 늦은 납부로 일자 필터를 검증한다.
        long late =
                fixture.payment(owner, active, LocalDate.of(2026, 10, 1), TODAY.plusDays(1), 500000, "MANUAL", null);
        fixture.payment(owner, active, AUGUST, TODAY, 500000, "MANUAL", DELETED_AT);
        deleteRow("tenants", "tenant_id", deletedTenant);

        mvc.perform(request(
                        "/v1/admin/payments",
                        "propertyId",
                        String.valueOf(building),
                        "from",
                        AUGUST.toString(),
                        "to",
                        AUGUST.toString(),
                        "paidFrom",
                        TODAY.toString(),
                        "paidTo",
                        TODAY.toString(),
                        "source",
                        "MANUAL",
                        "size",
                        "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(2))
                .andExpect(jsonPath("$.payments[0].paymentId").value(preserved))
                .andExpect(jsonPath("$.payments[0].tenantName").doesNotExist())
                .andExpect(jsonPath("$.payments[0].roomNumber").doesNotExist());
        mvc.perform(request(
                        "/v1/admin/payments",
                        "propertyId",
                        String.valueOf(building),
                        "from",
                        AUGUST.toString(),
                        "to",
                        AUGUST.toString(),
                        "paidFrom",
                        TODAY.toString(),
                        "paidTo",
                        TODAY.toString(),
                        "size",
                        "1",
                        "page",
                        "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(2))
                .andExpect(jsonPath("$.payments[0].paymentId").value(first))
                .andExpect(jsonPath("$.payments[0].propertyName").value("납부 건물"))
                .andExpect(jsonPath("$.payments[0].tenantName").value("납부 대상"))
                .andExpect(jsonPath("$.payments[0].roomNumber").value("납부101"))
                .andExpect(jsonPath("$.payments[0].userEmail").value("Find_%!@example.com"));
        mvc.perform(request(
                        "/v1/admin/payments",
                        "paymentId",
                        String.valueOf(first),
                        "tenantId",
                        String.valueOf(active),
                        "userId",
                        String.valueOf(owner)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1));
        mvc.perform(request("/v1/admin/payments", "paymentId", String.valueOf(late), "paidTo", TODAY.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(0));
        mvc.perform(request(
                        "/v1/admin/payments",
                        "paymentId",
                        String.valueOf(late),
                        "paidFrom",
                        TODAY.plusDays(1).toString(),
                        "paidTo",
                        TODAY.plusDays(1).toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1));
        mvc.perform(request("/v1/admin/payments", "paymentId", String.valueOf(first), "propertyId", "900000008"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(0));
        mvc.perform(request(
                        "/v1/admin/payments",
                        "from",
                        TODAY.toString(),
                        "to",
                        TODAY.toString(),
                        "userId",
                        String.valueOf(owner)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(0));
        mvc.perform(request("/v1/admin/payments", "paidFrom", TODAY.plusDays(1).toString(), "paidTo", TODAY.toString()))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.type").value("/problems/payment-date-range-invalid"));
        // 두 날짜가 유효해도 범위가 역전되면 기존 청구월과 같은 납부 조회 업무 오류(422)다.
        mvc.perform(request("/v1/admin/payments", "from", "2026-09-01", "to", AUGUST.toString()))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.type").value("/problems/payment-date-range-invalid"));
    }

    @Test
    void invalidNewEnumOrDateInputsAreRejectedAndMissingParentsRemain404() throws Exception {
        mvc.perform(request("/v1/admin/tenants", "contractStatus", "UNKNOWN"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value("/problems/query-param-invalid"));
        mvc.perform(request("/v1/admin/users/" + owner + "/fcm-tokens", "platform", "WEB"))
                .andExpect(status().isBadRequest());
        mvc.perform(request("/v1/admin/payments", "paidFrom", "2026-02-30")).andExpect(status().isBadRequest());
        mvc.perform(request("/v1/admin/users/900000008/tenants", "keyword", "대상"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.type").value("/problems/user-not-found"));
        mvc.perform(request("/v1/admin/properties/900000008/tenants", "keyword", "대상"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.type").value("/problems/property-not-found"));
    }

    private MockHttpServletRequestBuilder request(String path, String... params) {
        MockHttpServletRequestBuilder request = get(path).header(HttpHeaders.AUTHORIZATION, bearer);
        for (int index = 0; index < params.length; index += 2) request.param(params[index], params[index + 1]);
        return request;
    }

    private void assertSortedPages(
            String path, String arrayKey, String idKey, String sort, long[] expectedIds, String... filters)
            throws Exception {
        for (int index = 0; index < expectedIds.length; index++) {
            MockHttpServletRequestBuilder page =
                    request(path, filters).param("size", "1").param("page", String.valueOf(index + 1));
            if (sort != null) page.param("sort", sort);
            mvc.perform(page)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.totalElements").value(expectedIds.length))
                    .andExpect(jsonPath("$.page").value(index))
                    .andExpect(jsonPath("$.size").value(1))
                    .andExpect(jsonPath("$." + arrayKey + ".length()").value(1))
                    .andExpect(jsonPath("$." + arrayKey + "[0]." + idKey).value(expectedIds[index]));
        }
    }

    private void createdAt(String table, String idColumn, long id, LocalDateTime createdAt) {
        jdbc.sql("UPDATE " + table + " SET created_at = :createdAt WHERE " + idColumn + " = :id")
                .param("createdAt", createdAt)
                .param("id", id)
                .update();
    }

    private long tenant(
            long property, String room, String name, String phone, LocalDate start, LocalDate end, boolean parking) {
        TenantRow row = new TenantRow(owner, property, fixture.room(owner, property, room))
                .name(name)
                .phone(phone)
                .period(start, end);
        if (parking) row.parking("12가3456");
        return fixture.tenant(row);
    }

    private void userContact(long id, String email, String phone) {
        jdbc.sql("UPDATE users SET email = :email, phone = :phone WHERE user_id = :id")
                .params(Map.of("id", id, "email", email, "phone", phone))
                .update();
    }

    private void deleteRow(String table, String idColumn, long id) {
        jdbc.sql("UPDATE " + table + " SET deleted_at = :now WHERE " + idColumn + " = :id")
                .params(Map.of("id", id, "now", DELETED_AT))
                .update();
    }

    private long token(long user, String platform, boolean subscribed) {
        return jdbc.sql("""
                        INSERT INTO fcm_tokens (user_id, value, platform, silent_wakeup_subscribed, created_at, updated_at)
                        VALUES (:userId, :value, :platform, :subscribed, :now, :now)
                        RETURNING fcm_token_id
                        """)
                .params(Map.of(
                        "userId",
                        user,
                        "value",
                        "secret-registered-token-" + java.util.UUID.randomUUID(),
                        "platform",
                        platform,
                        "subscribed",
                        subscribed,
                        "now",
                        DELETED_AT))
                .query(Long.class)
                .single();
    }
}

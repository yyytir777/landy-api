package com.landy.core.maintenance.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

import java.util.List;

import org.hibernate.Session;
import org.hibernate.SessionFactory;
import org.hibernate.cfg.Configuration;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.jpa.repository.support.JpaRepositoryFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.landy.core.fixture.PostgresFlywayTestFixture;
import com.landy.core.fixture.SharedPostgres;
import com.landy.core.maintenance.domain.entity.MaintenanceVendor;
import com.landy.core.maintenance.implementation.MaintenanceVendorReader;
import com.landy.core.maintenance.infra.persistence.MaintenanceVendorSearchRepository;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;
import com.landy.usecases.maintenance.application.dto.MaintenanceMapClusterResponse;
import com.landy.usecases.maintenance.application.dto.MaintenanceMapVendor;
import com.landy.usecases.maintenance.application.dto.MaintenanceMapVendorListResponse;
import com.landy.usecases.maintenance.application.dto.MaintenanceVendorResponse;
import com.landy.usecases.maintenance.application.type.ExternalMaintenanceCategory;
import com.landy.usecases.maintenance.application.type.MaintenanceMapMarkerType;

@Testcontainers(disabledWithoutDocker = true)
class MaintenanceVendorQueryServiceTest {

    static final SharedPostgres.Database POSTGRES = SharedPostgres.newDatabase();

    static JdbcTemplate jdbc;
    static SessionFactory sessionFactory;

    private Session session;
    private MaintenanceVendorReader maintenanceVendorReader;

    @BeforeAll
    static void setup() {
        PostgresFlywayTestFixture.configure()
                .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .locations("classpath:db/migration")
                .load()
                .migrate();
        DriverManagerDataSource ds =
                new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        jdbc = new JdbcTemplate(ds);
        sessionFactory = new Configuration()
                .addAnnotatedClass(MaintenanceVendor.class)
                .setProperty("hibernate.connection.url", POSTGRES.getJdbcUrl())
                .setProperty("hibernate.connection.username", POSTGRES.getUsername())
                .setProperty("hibernate.connection.password", POSTGRES.getPassword())
                .setProperty("hibernate.hbm2ddl.auto", "validate")
                .setProperty("hibernate.jpa_callbacks.enabled", "false")
                .buildSessionFactory();
    }

    @AfterAll
    static void closeSessionFactory() {
        if (sessionFactory != null) sessionFactory.close();
    }

    @BeforeEach
    void seed() {
        jdbc.execute("TRUNCATE maintenance_vendors RESTART IDENTITY");
        insert("좌표 없음", null, null, "ACTIVE", "[\"CLEANING\"]", false);
        insert("먼 업체", 1.0, 0.0, "ACTIVE", "[\"CLEANING\",\"PLUMBING\"]", false);
        insert("가까운 업체", 0.0, 0.0, "ACTIVE", "[\"CLEANING\"]", false);
        insert("동일 위치", 0.0, 0.0, "ACTIVE", "[\"CLEANING\"]", false);
        insert("다른 분야", 0.0, 0.0, "ACTIVE", "[\"ELECTRICAL\"]", false);
        insert("비활성", 0.0, 0.0, "INACTIVE", "[\"CLEANING\"]", false);
        insert("삭제", 0.0, 0.0, "ACTIVE", "[\"CLEANING\"]", true);
        session = sessionFactory.openSession();
        session.beginTransaction();
        MaintenanceVendorSearchRepository repository =
                new JpaRepositoryFactory(session).getRepository(MaintenanceVendorSearchRepository.class);
        maintenanceVendorReader = new MaintenanceVendorReader(repository, new tools.jackson.databind.json.JsonMapper());
    }

    @AfterEach
    void closeSession() {
        if (session != null) {
            try {
                if (session.getTransaction().isActive())
                    session.getTransaction().rollback();
            } finally {
                session.close();
            }
        }
    }

    @Test
    void filtersActiveCategoryAndSortsDistanceWithNullLastThenId() {
        var page = maintenanceVendorReader.findVendors(ExternalMaintenanceCategory.CLEANING, 0.0, 0.0, 1, 20, null);
        assertThat(page.items()).extracting(MaintenanceVendorResponse::vendorId).containsExactly(3L, 4L, 2L, 1L);
        assertThat(page.items().getFirst().distanceKm()).isCloseTo(0.0, within(0.0001));
        assertThat(page.items().get(2).distanceKm()).isCloseTo(111.195, within(0.01));
        assertThat(page.items().getLast().distanceKm()).isNull();
    }

    @Test
    void noCoordinatesUsesIdOrderingAndOneBasedBoundedPagination() {
        var first = maintenanceVendorReader.findVendors(null, null, null, 1, 2, null);
        var second = maintenanceVendorReader.findVendors(null, null, null, 2, 2, null);
        assertThat(first.items())
                .extracting(MaintenanceVendorResponse::vendorId)
                .containsExactly(1L, 2L);
        assertThat(second.items())
                .extracting(MaintenanceVendorResponse::vendorId)
                .containsExactly(3L, 4L);
        assertThat(first.items()).allSatisfy(v -> assertThat(v.distanceKm()).isNull());
        assertThat(first.page()).isEqualTo(1);
        assertThat(first.hasNext()).isTrue();
        assertThat(maintenanceVendorReader
                        .findVendors(null, null, null, 3, 2, null)
                        .hasNext())
                .isFalse();
        var beyondJpaOffset = maintenanceVendorReader.findVendors(null, null, null, Integer.MAX_VALUE, 100, null);
        assertThat(beyondJpaOffset.items()).isEmpty();
        assertThat(beyondJpaOffset.page()).isEqualTo(Integer.MAX_VALUE);
        assertThat(beyondJpaOffset.hasNext()).isFalse();
    }

    @Test
    void rejectsInvalidCoordinatePairsAndPagination() {
        assertThatThrownBy(() -> maintenanceVendorReader.findVendors(null, 37.0, null, 1, 20, null))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> maintenanceVendorReader.findVendors(null, Double.NaN, 0.0, 1, 20, null))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> maintenanceVendorReader.findVendors(null, 91.0, 0.0, 1, 20, null))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> maintenanceVendorReader.findVendors(null, null, null, 0, 20, null))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> maintenanceVendorReader.findVendors(null, null, null, 1, 101, null))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void searchesTrimmedCaseInsensitiveNameSubstringsAcrossAllLocations() {
        insert("Global Repair North", 65.0, -120.0, "ACTIVE", "[\"CLEANING\"]", false);
        insert("global REPAIR South", -40.0, 170.0, "ACTIVE", "[\"CLEANING\"]", false);
        insert("Global repair no location", null, null, "ACTIVE", "[\"CLEANING\"]", false);
        jdbc.update(
                "update maintenance_vendors set address='repair',service_area_description='repair' where vendor_id=1");

        var result = maintenanceVendorReader.findVendors(null, null, null, 1, 20, "  RePaIr \t");

        assertThat(result.items())
                .extracting(MaintenanceVendorResponse::vendorId)
                .containsExactly(8L, 9L, 10L);
        assertThat(result.hasNext()).isFalse();
    }

    @Test
    void keywordSearchPreservesActiveCategoryAndDistanceOrdering() {
        jdbc.update("update maintenance_vendors set name='검색 ' || name");

        var result = maintenanceVendorReader.findVendors(ExternalMaintenanceCategory.CLEANING, 0.0, 0.0, 1, 20, "검색");

        assertThat(result.items())
                .extracting(MaintenanceVendorResponse::vendorId)
                .containsExactly(3L, 4L, 2L, 1L);
        assertThat(result.items().getFirst().distanceKm()).isCloseTo(0.0, within(0.0001));
        assertThat(result.items().get(2).distanceKm()).isCloseTo(111.195, within(0.01));
        assertThat(result.items().getLast().distanceKm()).isNull();
    }

    @Test
    void calculatesDistanceWithLongitudeBeforeLatitude() {
        insert("북쪽 수리", 60.0, 11.0, "ACTIVE", "[\"CLEANING\"]", false);

        var result = maintenanceVendorReader.findVendors(null, 60.0, 10.0, 1, 20, "북쪽");

        assertThat(result.items()).singleElement().satisfies(vendor -> {
            assertThat(vendor.name()).isEqualTo("북쪽 수리");
            assertThat(vendor.distanceKm()).isCloseTo(55.597, within(0.001));
        });
    }

    @Test
    void treatsSqlWildcardAndEscapeCharactersAsLiteralNameText() {
        insert("100% 청소", null, null, "ACTIVE", "[\"CLEANING\"]", false);
        insert("1000 청소", null, null, "ACTIVE", "[\"CLEANING\"]", false);
        insert("A_B 수리", null, null, "ACTIVE", "[\"CLEANING\"]", false);
        insert("AXB 수리", null, null, "ACTIVE", "[\"CLEANING\"]", false);
        insert("경로\\수리", null, null, "ACTIVE", "[\"CLEANING\"]", false);
        insert("경로수리", null, null, "ACTIVE", "[\"CLEANING\"]", false);
        insert("느낌! 수리", null, null, "ACTIVE", "[\"CLEANING\"]", false);
        insert("느낌 수리", null, null, "ACTIVE", "[\"CLEANING\"]", false);

        assertThat(maintenanceVendorReader
                        .findVendors(null, null, null, 1, 20, "%")
                        .items())
                .extracting(MaintenanceVendorResponse::vendorId)
                .containsExactly(8L);
        assertThat(maintenanceVendorReader
                        .findVendors(null, null, null, 1, 20, "_")
                        .items())
                .extracting(MaintenanceVendorResponse::vendorId)
                .containsExactly(10L);
        assertThat(maintenanceVendorReader
                        .findVendors(null, null, null, 1, 20, "\\")
                        .items())
                .extracting(MaintenanceVendorResponse::vendorId)
                .containsExactly(12L);
        assertThat(maintenanceVendorReader
                        .findVendors(null, null, null, 1, 20, "!")
                        .items())
                .extracting(MaintenanceVendorResponse::vendorId)
                .containsExactly(14L);
    }

    @Test
    void filtersBeforePaginationAndComputesHasNextFromMatchingVendorsOnly() {
        insert("검색 첫째", null, null, "ACTIVE", "[\"CLEANING\"]", false);
        insert("관련 없는 업체", null, null, "ACTIVE", "[\"CLEANING\"]", false);
        insert("검색 둘째", null, null, "ACTIVE", "[\"CLEANING\"]", false);
        insert("검색 셋째", null, null, "ACTIVE", "[\"CLEANING\"]", false);
        insert("마지막 비검색 업체", null, null, "INACTIVE", "[\"CLEANING\"]", false);

        var first = maintenanceVendorReader.findVendors(null, null, null, 1, 2, "검색");
        var second = maintenanceVendorReader.findVendors(null, null, null, 2, 2, "검색");
        var missing = maintenanceVendorReader.findVendors(null, null, null, 1, 2, "일치 없음");

        assertThat(first.items())
                .extracting(MaintenanceVendorResponse::vendorId)
                .containsExactly(8L, 10L);
        assertThat(first.page()).isEqualTo(1);
        assertThat(first.size()).isEqualTo(2);
        assertThat(first.hasNext()).isTrue();
        assertThat(second.items())
                .extracting(MaintenanceVendorResponse::vendorId)
                .containsExactly(11L);
        assertThat(second.page()).isEqualTo(2);
        assertThat(second.hasNext()).isFalse();
        assertThat(missing.items()).isEmpty();
        assertThat(missing.hasNext()).isFalse();
    }

    @Test
    void blankKeywordsKeepExistingUnfilteredListing() {
        for (String keyword : new String[] {null, "", " \t\r\n "}) {
            var result = maintenanceVendorReader.findVendors(null, null, null, 1, 20, keyword);
            assertThat(result.items())
                    .extracting(MaintenanceVendorResponse::vendorId)
                    .containsExactly(1L, 2L, 3L, 4L, 5L);
            assertThat(result.hasNext()).isFalse();
        }
    }

    @Test
    void validatesKeywordLengthAfterTrimInUtf16CodeUnits() {
        String boundary = "가".repeat(100);
        String supplementaryBoundary = "🔧".repeat(50);
        insert(boundary, null, null, "ACTIVE", "[\"CLEANING\"]", false);
        insert(supplementaryBoundary, null, null, "ACTIVE", "[\"CLEANING\"]", false);

        assertThat(maintenanceVendorReader
                        .findVendors(null, null, null, 1, 20, "  " + boundary + "  ")
                        .items())
                .extracting(MaintenanceVendorResponse::vendorId)
                .containsExactly(8L);
        assertThat(maintenanceVendorReader
                        .findVendors(null, null, null, 1, 20, supplementaryBoundary)
                        .items())
                .extracting(MaintenanceVendorResponse::vendorId)
                .containsExactly(9L);
        for (String keyword : new String[] {"가".repeat(101), supplementaryBoundary + "가"}) {
            assertThatThrownBy(() -> maintenanceVendorReader.findVendors(null, null, null, 1, 20, keyword))
                    .isInstanceOfSatisfying(
                            BusinessException.class,
                            e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.QUERY_PARAM_INVALID));
        }
    }

    @Test
    void detailHidesInactiveDeletedAndPhone() {
        jdbc.update("""
                update maintenance_vendors set source='DAANGN',source_id='private-profile',
                    source_url='https://example.com/private-profile',source_collected_at=now(),
                    introduction='전화 010-private',source_category='원본 업종'
                where vendor_id=1
                """);
        assertThat(maintenanceVendorReader.getVendor(1L).name()).isEqualTo("좌표 없음");
        for (long id : new long[] {6, 7, 999})
            assertThatThrownBy(() -> maintenanceVendorReader.getVendor(id))
                    .isInstanceOfSatisfying(
                            BusinessException.class,
                            e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.MAINTENANCE_VENDOR_NOT_FOUND));
        String json =
                new tools.jackson.databind.json.JsonMapper().writeValueAsString(maintenanceVendorReader.getVendor(1L));
        assertThat(json).doesNotContain("phone", "010-private", "source", "introduction", "private-profile", "원본 업종");
    }

    @Test
    void mapIncludesVendorsOnTheBoundaryAndExcludesOutsideInactiveDeletedAndNullCoordinates() {
        seedMap();
        mapVendor("남동 경계", 37.0, 128.0, "ACTIVE", "CLEANING", null, false);
        mapVendor("북서 경계", 38.0, 127.0, "ACTIVE", "CLEANING", null, false);
        mapVendor("남쪽 변", 37.0, 127.5, "ACTIVE", "CLEANING", null, false);
        mapVendor("북쪽 변", 38.0, 127.5, "ACTIVE", "CLEANING", null, false);
        mapVendor("서쪽 변", 37.5, 127.0, "ACTIVE", "CLEANING", null, false);
        mapVendor("동쪽 변", 37.5, 128.0, "ACTIVE", "CLEANING", null, false);

        var result = maintenanceVendorReader.findMapVendors(null, 37.0, 127.0, 38.0, 128.0, 300);

        assertThat(result.items())
                .extracting(MaintenanceMapVendor::vendorId)
                .containsExactly(1L, 2L, 3L, 9L, 10L, 11L, 12L, 13L, 14L, 15L);
        assertThat(result.items())
                .extracting(MaintenanceMapVendor::name)
                .doesNotContain("위도 밖", "경도 밖", "좌표 없음", "비활성", "삭제");
        assertThat(result.truncated()).isFalse();
    }

    @Test
    void mapFiltersByServiceCategoryAndCarriesLocationLabel() {
        seedMap();

        var result = maintenanceVendorReader.findMapVendors(
                ExternalMaintenanceCategory.CLEANING, 37.0, 127.0, 38.0, 128.0, 300);

        assertThat(result.items()).extracting(MaintenanceMapVendor::vendorId).containsExactly(1L, 3L);
        assertThat(result.items().getFirst().sourceLocationLabel()).isEqualTo("역삼동");
        assertThat(result.items().getFirst().categories()).containsExactly(ExternalMaintenanceCategory.CLEANING);
    }

    @Test
    void mapAndSingletonClustersUseTheSameMultiCategoryMembershipAsTheList() {
        jdbc.execute("TRUNCATE maintenance_vendors RESTART IDENTITY");
        insert("청소와 배관", 37.5, 127.5, "ACTIVE", "[\"CLEANING\",\"PLUMBING\"]", false);
        insert("배관만", 37.5, 127.5, "ACTIVE", "[\"PLUMBING\"]", false);
        insert("전기만", 37.5, 127.5, "ACTIVE", "[\"ELECTRICAL\"]", false);
        jdbc.update("update maintenance_vendors set map_category=case when vendor_id=1 then 'ETC' else 'CLEANING' end");

        var list = maintenanceVendorReader.findVendors(ExternalMaintenanceCategory.CLEANING, null, null, 1, 20, null);
        var map = maintenanceVendorReader.findMapVendors(
                ExternalMaintenanceCategory.CLEANING, 37.0, 127.0, 38.0, 128.0, 300);
        var clusters = maintenanceVendorReader.findMapClusters(
                ExternalMaintenanceCategory.CLEANING, 37.0, 127.0, 38.0, 128.0, 12, 300);

        assertThat(list.items()).extracting(MaintenanceVendorResponse::vendorId).containsExactly(1L);
        assertThat(map.items()).extracting(MaintenanceMapVendor::vendorId).containsExactly(1L);
        assertThat(map.items().getFirst().categories())
                .containsExactly(ExternalMaintenanceCategory.CLEANING, ExternalMaintenanceCategory.PLUMBING);
        assertThat(clusters.totalCount()).isEqualTo(1);
        assertThat(clusters.items()).singleElement().satisfies(marker -> {
            assertThat(marker.type()).isEqualTo(MaintenanceMapMarkerType.VENDOR);
            assertThat(marker.vendor()).isEqualTo(map.items().getFirst());
        });

        var electrical = maintenanceVendorReader.findMapVendors(
                ExternalMaintenanceCategory.ELECTRICAL, 37.0, 127.0, 38.0, 128.0, 300);
        assertThat(electrical.items())
                .extracting(MaintenanceMapVendor::vendorId)
                .containsExactly(3L);
        var plumbing = maintenanceVendorReader.findMapClusters(
                ExternalMaintenanceCategory.PLUMBING, 37.0, 127.0, 38.0, 128.0, 12, 300);
        assertThat(plumbing.items())
                .extracting(marker -> marker.vendor().vendorId())
                .containsExactly(1L, 2L);
        var emptyMap = maintenanceVendorReader.findMapVendors(
                ExternalMaintenanceCategory.APPLIANCE, 37.0, 127.0, 38.0, 128.0, 300);
        assertThat(emptyMap.items()).isEmpty();
        assertThat(emptyMap.truncated()).isFalse();
        var emptyClusters = maintenanceVendorReader.findMapClusters(
                ExternalMaintenanceCategory.APPLIANCE, 37.0, 127.0, 38.0, 128.0, 12, 300);
        assertThat(emptyClusters.items()).isEmpty();
        assertThat(emptyClusters.totalCount()).isZero();
        assertThat(emptyClusters.truncated()).isFalse();
    }

    @Test
    void clusterCountsEachMatchingMultiCategoryVendorOnceBeforeApplyingMarkerLimit() {
        jdbc.execute("TRUNCATE maintenance_vendors RESTART IDENTITY");
        for (int i = 0; i < 10; i++) {
            insert("복수 분야 " + i, 37.5, 127.5, "ACTIVE", "[\"CLEANING\",\"PLUMBING\"]", false);
        }
        insert("떨어진 청소", 37.8, 127.8, "ACTIVE", "[\"CLEANING\"]", false);
        insert("다른 분야", 37.5, 127.5, "ACTIVE", "[\"ELECTRICAL\"]", false);

        var filtered = maintenanceVendorReader.findMapClusters(
                ExternalMaintenanceCategory.CLEANING, 37.0, 127.0, 38.0, 128.0, 12, 1);
        assertThat(filtered.totalCount()).isEqualTo(11);
        assertThat(filtered.truncated()).isTrue();
        assertThat(filtered.items()).singleElement().satisfies(marker -> {
            assertThat(marker.type()).isEqualTo(MaintenanceMapMarkerType.CLUSTER);
            assertThat(marker.count()).isEqualTo(10);
        });

        var all = maintenanceVendorReader.findMapClusters(null, 37.0, 127.0, 38.0, 128.0, 12, 300);
        assertThat(all.totalCount()).isEqualTo(12);
        assertThat(all.items()).extracting(marker -> marker.count()).containsExactly(11L, 1L);
        assertThat(all.truncated()).isFalse();
    }

    @Test
    void mapRejectsMissingNonFiniteOutOfRangeLatitudeInvertedBoundsAndLimit() {
        seedMap();

        assertThatThrownBy(() -> maintenanceVendorReader.findMapVendors(null, null, 127.0, 38.0, 128.0, 300))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.QUERY_PARAM_INVALID));
        for (Double[] bounds : new Double[][] {
            {37.0, null, 38.0, 128.0},
            {37.0, 127.0, null, 128.0},
            {37.0, 127.0, 38.0, null},
            {Double.NaN, 127.0, 38.0, 128.0},
            {37.0, Double.POSITIVE_INFINITY, 38.0, 128.0},
            {-91.0, 127.0, 38.0, 128.0},
            {37.0, 127.0, 91.0, 128.0},
            {38.0, 127.0, 38.0, 128.0},
            {38.0, 127.0, 37.0, 128.0}
        }) {
            assertThatThrownBy(() -> maintenanceVendorReader.findMapVendors(
                            null, bounds[0], bounds[1], bounds[2], bounds[3], 300))
                    .isInstanceOf(BusinessException.class);
        }
        for (int limit : new int[] {0, -1, 501}) {
            assertThatThrownBy(() -> maintenanceVendorReader.findMapVendors(null, 37.0, 127.0, 38.0, 128.0, limit))
                    .isInstanceOf(BusinessException.class);
        }
    }

    @Test
    void mapClampsOutOfRangeLongitudeInsteadOfRejectingIt() {
        seedMap();

        var clamped = maintenanceVendorReader.findMapVendors(null, 37.0, -400.0, 38.0, 400.0, 300);

        assertThat(clamped.items())
                .extracting(MaintenanceMapVendor::vendorId)
                .isEqualTo(maintenanceVendorReader.findMapVendors(null, 37.0, -180.0, 38.0, 180.0, 300).items().stream()
                        .map(MaintenanceMapVendor::vendorId)
                        .toList());
        // clamp 후 bbox가 경도 전 범위로 넓어지므로 원래 bbox 밖이던 "경도 밖"(5L)까지 들어온다.
        assertThat(clamped.items()).extracting(MaintenanceMapVendor::vendorId).containsExactly(1L, 2L, 3L, 5L, 9L);
    }

    @Test
    void mapPreservesInvertedAndCollapsedClampedLongitudeBehavior() {
        jdbc.execute("TRUNCATE maintenance_vendors RESTART IDENTITY");
        mapVendor("동쪽 끝", 37.5, 180.0, "ACTIVE", "CLEANING", null, false);
        mapVendor("경도선 밖", 37.5, 179.9, "ACTIVE", "CLEANING", null, false);

        MaintenanceMapVendorListResponse inverted =
                maintenanceVendorReader.findMapVendors(null, 37.0, 180.0, 38.0, 170.0, 300);
        assertThat(inverted.items()).isEmpty();
        assertThat(inverted.truncated()).isFalse();
        MaintenanceMapVendorListResponse collapsed =
                maintenanceVendorReader.findMapVendors(null, 37.0, 181.0, 38.0, 182.0, 300);
        assertThat(collapsed.items()).extracting(MaintenanceMapVendor::vendorId).containsExactly(1L);
        assertThat(collapsed.truncated()).isFalse();
    }

    @Test
    void sqlCoordinateChangesReachMapAndClustersWithoutRefresh() {
        jdbc.execute("TRUNCATE maintenance_vendors RESTART IDENTITY");
        for (int i = 0; i < 10; i++) {
            mapVendor("이동 업체 " + i, 37.5, 127.5, "ACTIVE", "CLEANING", null, false);
        }
        assertThat(maintenanceVendorReader
                        .findMapVendors(null, 37.0, 127.0, 38.0, 128.0, 300)
                        .items())
                .hasSize(10);
        assertThat(maintenanceVendorReader
                        .findMapClusters(null, 37.0, 127.0, 38.0, 128.0, 12, 300)
                        .totalCount())
                .isEqualTo(10);

        // 별도 자동 커밋 연결에서 수정한다. 다음 요청처럼 기존 엔티티 캐시를 비우고 다시 읽는다.
        jdbc.update("UPDATE maintenance_vendors SET latitude = 35.5, longitude = 129.5");
        session.clear();
        assertThat(maintenanceVendorReader
                        .findMapVendors(null, 37.0, 127.0, 38.0, 128.0, 300)
                        .items())
                .isEmpty();
        assertThat(maintenanceVendorReader
                        .findMapClusters(null, 37.0, 127.0, 38.0, 128.0, 12, 300)
                        .totalCount())
                .isZero();
        MaintenanceMapVendorListResponse movedMap =
                maintenanceVendorReader.findMapVendors(null, 35.0, 129.0, 36.0, 130.0, 300);
        assertThat(movedMap.items()).hasSize(10).allSatisfy(vendor -> {
            assertThat(vendor.latitude()).isEqualTo(35.5);
            assertThat(vendor.longitude()).isEqualTo(129.5);
        });
        MaintenanceMapClusterResponse movedClusters =
                maintenanceVendorReader.findMapClusters(null, 35.0, 129.0, 36.0, 130.0, 12, 300);
        assertThat(movedClusters.totalCount()).isEqualTo(10);
        assertThat(movedClusters.items()).singleElement().satisfies(marker -> {
            assertThat(marker.type()).isEqualTo(MaintenanceMapMarkerType.CLUSTER);
            assertThat(marker.count()).isEqualTo(10);
            assertThat(marker.latitude()).isEqualTo(35.5);
            assertThat(marker.longitude()).isEqualTo(129.5);
            assertThat(marker.bounds().swLat()).isEqualTo(35.5);
            assertThat(marker.bounds().neLat()).isEqualTo(35.5);
            assertThat(marker.bounds().swLng()).isEqualTo(129.5);
            assertThat(marker.bounds().neLng()).isEqualTo(129.5);
        });

        jdbc.update("UPDATE maintenance_vendors SET status = 'INACTIVE' WHERE vendor_id <= 5");
        jdbc.update("UPDATE maintenance_vendors SET deleted_at = now() WHERE vendor_id > 5");
        session.clear();
        assertThat(maintenanceVendorReader
                        .findMapVendors(null, 35.0, 129.0, 36.0, 130.0, 300)
                        .items())
                .isEmpty();
        assertThat(maintenanceVendorReader
                        .findMapClusters(null, 35.0, 129.0, 36.0, 130.0, 12, 300)
                        .totalCount())
                .isZero();
    }

    @Test
    void mapTruncatesAtLimitWithoutDroppingTheLimitthItem() {
        seedMap();

        var truncated = maintenanceVendorReader.findMapVendors(null, 37.0, 127.0, 38.0, 128.0, 2);
        var exact = maintenanceVendorReader.findMapVendors(null, 37.0, 127.0, 38.0, 128.0, 4);

        assertThat(truncated.items()).hasSize(2);
        assertThat(truncated.truncated()).isTrue();
        assertThat(exact.items()).hasSize(4);
        assertThat(exact.truncated()).isFalse();
    }

    private void seedMap() {
        jdbc.execute("TRUNCATE maintenance_vendors RESTART IDENTITY");
        mapVendor("경계 안", 37.5, 127.5, "ACTIVE", "CLEANING", "역삼동", false);
        mapVendor("남서 경계", 37.0, 127.0, "ACTIVE", "PLUMBING", "논현동", false);
        mapVendor("북동 경계", 38.0, 128.0, "ACTIVE", "CLEANING", "삼성동", false);
        mapVendor("위도 밖", 38.1, 127.5, "ACTIVE", "CLEANING", "북쪽동", false);
        mapVendor("경도 밖", 37.5, 128.1, "ACTIVE", "CLEANING", "동쪽동", false);
        mapVendor("좌표 없음", null, null, "ACTIVE", "CLEANING", "무좌표동", false);
        mapVendor("비활성", 37.5, 127.5, "INACTIVE", "CLEANING", "역삼동", false);
        mapVendor("삭제", 37.5, 127.5, "ACTIVE", "CLEANING", "역삼동", true);
        mapVendor("분류 없음", 37.6, 127.6, "ACTIVE", null, null, false);
    }

    @Test
    void clusterThresholdUsesAllFilteredVendorsAndKeepsSingletons() {
        jdbc.execute("TRUNCATE maintenance_vendors RESTART IDENTITY");
        for (int i = 0; i < 9; i++) {
            mapVendor("같은 칸 " + i, 37.5, 127.5, "ACTIVE", "CLEANING", "역삼동", false);
        }
        assertThat(maintenanceVendorReader
                        .findMapClusters(null, 37.0, 127.0, 38.0, 128.0, 12, 300)
                        .items())
                .hasSize(9)
                .allSatisfy(marker -> {
                    assertThat(marker.type()).isEqualTo(MaintenanceMapMarkerType.VENDOR);
                    assertThat(marker.count()).isEqualTo(1);
                    assertThat(marker.vendor()).isNotNull();
                });
        var limited = maintenanceVendorReader.findMapClusters(null, 37.0, 127.0, 38.0, 128.0, 12, 2);
        assertThat(limited.totalCount()).isEqualTo(9);
        assertThat(limited.truncated()).isTrue();
        assertThat(limited.items())
                .extracting(marker -> marker.vendor().vendorId())
                .containsExactly(1L, 2L);
        mapVendor("떨어진 업체", 37.8, 127.8, "ACTIVE", "PLUMBING", null, false);

        var clustered = maintenanceVendorReader.findMapClusters(null, 37.0, 127.0, 38.0, 128.0, 12, 300);
        assertThat(clustered.totalCount()).isEqualTo(10);
        assertThat(clustered.truncated()).isFalse();
        assertThat(clustered.items()).hasSize(2);
        assertThat(clustered.items().getFirst().type()).isEqualTo(MaintenanceMapMarkerType.CLUSTER);
        assertThat(clustered.items().getFirst().count()).isEqualTo(9);
        assertThat(clustered.items().getFirst().vendor()).isNull();
        assertThat(clustered.items().getFirst().bounds().swLat()).isEqualTo(37.5);
        assertThat(clustered.items().getLast().vendor().name()).isEqualTo("떨어진 업체");

        var filtered = maintenanceVendorReader.findMapClusters(
                ExternalMaintenanceCategory.CLEANING, 37.0, 127.0, 38.0, 128.0, 12, 300);
        assertThat(filtered.totalCount()).isEqualTo(9);
        assertThat(filtered.items()).hasSize(9);

        jdbc.update("update maintenance_vendors set latitude=37.6,longitude=127.6 where vendor_id between 3 and 9");
        var split = maintenanceVendorReader.findMapClusters(null, 37.0, 127.0, 38.0, 128.0, 12, 300);
        assertThat(split.items()).extracting(marker -> marker.count()).containsExactly(2L, 7L, 1L);
        assertThat(split.items().getFirst().type()).isEqualTo(MaintenanceMapMarkerType.CLUSTER);
    }

    @Test
    void clusteringCountsBeyondLegacyLimitBeforeApplyingMarkerLimit() {
        jdbc.execute("TRUNCATE maintenance_vendors RESTART IDENTITY");
        jdbc.update("""
                insert into maintenance_vendors(name,latitude,longitude,status,categories,created_at,updated_at)
                select '밀집 업체 ' || n,37.5,127.5,'ACTIVE','["CLEANING"]'::jsonb,now(),now()
                from generate_series(1, 601) n
                """);
        mapVendor("별도 칸", 37.8, 127.8, "ACTIVE", "CLEANING", null, false);

        var result = maintenanceVendorReader.findMapClusters(null, 37.0, 127.0, 38.0, 128.0, 12, 1);
        assertThat(result.totalCount()).isEqualTo(602);
        assertThat(result.items()).hasSize(1);
        assertThat(result.items().getFirst().count()).isEqualTo(601);
        assertThat(result.truncated()).isTrue();
        assertThat(maintenanceVendorReader
                        .findMapClusters(null, 37.0, 127.0, 38.0, 128.0, 12, 2)
                        .truncated())
                .isFalse();
    }

    @Test
    void fixedGridSurvivesPanningAndSplitsOnZoomWithoutLosingVendors() {
        jdbc.execute("TRUNCATE maintenance_vendors RESTART IDENTITY");
        for (int i = 0; i < 10; i++) {
            mapVendor("업체 " + i, 37.5, 127.5 + i * 0.0001, "ACTIVE", "CLEANING", null, false);
        }
        var overview = maintenanceVendorReader.findMapClusters(null, 37.0, 127.0, 38.0, 128.0, 12, 300);
        var panned = maintenanceVendorReader.findMapClusters(null, 37.1, 127.1, 38.1, 128.1, 12, 300);
        var zoomed = maintenanceVendorReader.findMapClusters(null, 37.0, 127.0, 38.0, 128.0, 22, 300);

        assertThat(overview.items()).hasSize(1).isEqualTo(panned.items());
        assertThat(overview.items().getFirst().count()).isEqualTo(10);
        assertThat(overview.items().getFirst().longitude()).isCloseTo(127.50045, within(0.000001));
        assertThat(overview.items().getFirst().bounds().neLng()).isCloseTo(127.5009, within(0.000001));
        assertThat(zoomed.items()).hasSize(10).allSatisfy(marker -> {
            assertThat(marker.type()).isEqualTo(MaintenanceMapMarkerType.VENDOR);
            assertThat(marker.count()).isEqualTo(1);
        });
    }

    @Test
    void fixedGridGroupsBothSidesOfOriginAndSeparatesNeighboringCells() {
        jdbc.execute("TRUNCATE maintenance_vendors RESTART IDENTITY");
        // zoom=2에서는 한 칸이 경도 33.75도다. 원점 칸의 경계 ±16.875도 양쪽을 조회한다.
        for (int i = 0; i < 3; i++) {
            mapVendor("원점 동쪽 " + i, 0.0, 16.874, "ACTIVE", null, null, false);
            mapVendor("원점 서쪽 " + i, 0.0, -16.874, "ACTIVE", null, null, false);
        }
        for (int i = 0; i < 2; i++) {
            mapVendor("다음 동쪽 칸 " + i, 0.0, 16.876, "ACTIVE", null, null, false);
            mapVendor("다음 서쪽 칸 " + i, 0.0, -16.876, "ACTIVE", null, null, false);
        }

        var result = maintenanceVendorReader.findMapClusters(null, -1.0, -20.0, 1.0, 20.0, 2, 300);

        assertThat(result.totalCount()).isEqualTo(10);
        assertThat(result.truncated()).isFalse();
        assertThat(result.items()).extracting(marker -> marker.count()).containsExactly(6L, 2L, 2L);
        assertThat(result.items())
                .extracting(marker -> marker.clusterId())
                .containsExactly("grid-v2:2:0:0:ALL", "grid-v2:2:1:0:ALL", "grid-v2:2:-1:0:ALL");
    }

    @Test
    void clusterQueryPreservesVisibilityFiltersAndSupportsEmptyAndPolarBounds() {
        seedMap();
        var result = maintenanceVendorReader.findMapClusters(null, 37.0, 127.0, 38.0, 128.0, 12, 300);
        assertThat(result.totalCount()).isEqualTo(4);
        assertThat(result.items())
                .extracting(marker -> marker.vendor().vendorId())
                .containsExactly(1L, 2L, 3L, 9L);
        var empty = maintenanceVendorReader.findMapClusters(null, -90.0, -180.0, -80.0, 180.0, 0, 300);
        assertThat(empty.items()).isEmpty();
        assertThat(empty.totalCount()).isZero();
        assertThat(empty.truncated()).isFalse();

        mapVendor("북극", 90.0, 180.0, "ACTIVE", null, null, false);
        mapVendor("남극", -90.0, -180.0, "ACTIVE", null, null, false);
        var world = maintenanceVendorReader.findMapClusters(null, -90.0, -400.0, 90.0, 400.0, 0, 300);
        assertThat(world.totalCount()).isEqualTo(8);
        assertThat(world.items()).allSatisfy(marker -> {
            assertThat(marker.latitude()).isFinite();
            assertThat(marker.longitude()).isFinite();
        });
    }

    @Test
    void clustersPreserveEligibilityAndDuplicateCategoryMembership() {
        insert("범위 밖", 91.0, 0.0, "ACTIVE", "[]", false);
        insert("NaN", Double.NaN, 0.0, "ACTIVE", "[]", false);
        insert("분야 없음", 0.0, 0.0, "ACTIVE", "[]", false);
        insert("중복 분야", 0.0, 0.0, "ACTIVE", "[\"CLEANING\",\"CLEANING\",\"PLUMBING\"]", false);

        assertThat(maintenanceVendorReader
                        .findMapClusters(null, -90.0, -180.0, 90.0, 180.0, 12, 300)
                        .totalCount())
                .isEqualTo(6);
        assertThat(maintenanceVendorReader
                        .findMapClusters(ExternalMaintenanceCategory.CLEANING, -90.0, -180.0, 90.0, 180.0, 12, 300)
                        .totalCount())
                .isEqualTo(4);
        MaintenanceMapClusterResponse plumbing = maintenanceVendorReader.findMapClusters(
                ExternalMaintenanceCategory.PLUMBING, -90.0, -180.0, 90.0, 180.0, 12, 300);
        assertThat(plumbing.totalCount()).isEqualTo(2);
        assertThat(plumbing.items().getLast().vendor().categories())
                .containsExactly(
                        ExternalMaintenanceCategory.CLEANING,
                        ExternalMaintenanceCategory.CLEANING,
                        ExternalMaintenanceCategory.PLUMBING);
    }

    @Test
    void clustersExpandSmallTotalsBeforeLimitAndPreservePublicFields() {
        jdbc.execute("TRUNCATE maintenance_vendors RESTART IDENTITY");
        mapVendor("단독 분야", 0.0, 0.0, "ACTIVE", "PLUMBING", "원점", false);
        for (int i = 1; i < 9; i++) {
            mapVendor("여러 셀 " + i, 0.0, i % 2 == 0 ? 0.0 : 1.0, "ACTIVE", "CLEANING", null, false);
        }
        MaintenanceMapClusterResponse all =
                maintenanceVendorReader.findMapClusters(null, -1.0, -1.0, 1.0, 2.0, 12, 300);
        MaintenanceMapClusterResponse limited =
                maintenanceVendorReader.findMapClusters(null, -1.0, -1.0, 1.0, 2.0, 12, 1);
        assertThat(all.totalCount()).isEqualTo(9);
        assertThat(all.items())
                .extracting(marker -> marker.vendor().vendorId())
                .containsExactly(1L, 2L, 3L, 4L, 5L, 6L, 7L, 8L, 9L);
        assertThat(all.items().getFirst().vendor())
                .isEqualTo(MaintenanceMapVendor.of(
                        1L, "단독 분야", 0.0, 0.0, List.of(ExternalMaintenanceCategory.PLUMBING), "원점"));
        assertThat(limited.totalCount()).isEqualTo(9);
        assertThat(limited.items()).containsExactly(all.items().getFirst());
        assertThat(limited.truncated()).isTrue();
    }

    @Test
    void clustersReadSourceRowsAtEveryZoom() {
        jdbc.execute("TRUNCATE maintenance_vendors RESTART IDENTITY");
        for (int i = 0; i < 10; i++) {
            mapVendor("같은 좌표 " + i, 37.5, 127.5, "ACTIVE", "CLEANING", null, false);
        }
        for (int zoom : new int[] {0, 4, 12, 13, 22}) {
            MaintenanceMapClusterResponse clusters =
                    maintenanceVendorReader.findMapClusters(null, 37.0, 127.0, 38.0, 128.0, zoom, 300);
            assertThat(clusters.totalCount()).isEqualTo(10);
            assertThat(clusters.items()).singleElement().satisfies(marker -> {
                assertThat(marker.clusterId()).startsWith("grid-v2:" + zoom + ":");
                assertThat(marker.count()).isEqualTo(10);
            });
        }
    }

    @Test
    void clustersExcludePointsJustOutsideTheViewportDespiteSpatialIndexRounding() {
        jdbc.execute("TRUNCATE maintenance_vendors RESTART IDENTITY");
        mapVendor("경계", 37.0, 127.000001, "ACTIVE", "CLEANING", null, false);
        mapVendor("서쪽 미세 경계 밖", 37.0, 127.0000009, "ACTIVE", "CLEANING", null, false);
        mapVendor("남쪽 미세 경계 밖", 36.9999999, 127.5, "ACTIVE", "CLEANING", null, false);
        MaintenanceMapClusterResponse clusters =
                maintenanceVendorReader.findMapClusters(null, 37.0, 127.000001, 38.0, 128.0, 12, 300);
        assertThat(clusters.totalCount()).isEqualTo(1);
        assertThat(clusters.items())
                .singleElement()
                .satisfies(marker -> assertThat(marker.vendor().vendorId()).isEqualTo(1L));
    }

    @Test
    void clusterQueryRejectsMissingOrInvalidZoomAndBounds() {
        for (Integer zoom : new Integer[] {null, -1, 23}) {
            assertThatThrownBy(() -> maintenanceVendorReader.findMapClusters(null, 37.0, 127.0, 38.0, 128.0, zoom, 300))
                    .isInstanceOf(BusinessException.class);
        }
        for (Double[] bounds : new Double[][] {
            {null, 127.0, 38.0, 128.0},
            {37.0, Double.NaN, 38.0, 128.0},
            {-91.0, 127.0, 38.0, 128.0},
            {38.0, 127.0, 37.0, 128.0},
            {37.0, 128.0, 38.0, 127.0}
        }) {
            assertThatThrownBy(() -> maintenanceVendorReader.findMapClusters(
                            null, bounds[0], bounds[1], bounds[2], bounds[3], 12, 300))
                    .isInstanceOf(BusinessException.class);
        }
        for (int limit : new int[] {0, 501}) {
            assertThatThrownBy(() -> maintenanceVendorReader.findMapClusters(null, 37.0, 127.0, 38.0, 128.0, 12, limit))
                    .isInstanceOf(BusinessException.class);
        }
    }

    private void mapVendor(
            String name,
            Double lat,
            Double lng,
            String status,
            String category,
            String locationLabel,
            boolean deleted) {
        jdbc.update(
                "insert into maintenance_vendors(name,phone,latitude,longitude,status,categories,source_location_label,created_at,updated_at,deleted_at) values(?,?,?,?,?,?::jsonb,?,now(),now(),case when ? then now() else null end)",
                name,
                "010-private",
                lat,
                lng,
                status,
                category == null ? "[]" : "[\"" + category + "\"]",
                locationLabel,
                deleted);
    }

    private void insert(String name, Double lat, Double lng, String status, String categories, boolean deleted) {
        jdbc.update(
                "insert into maintenance_vendors(name,phone,latitude,longitude,status,categories,created_at,updated_at,deleted_at) values(?,?,?,?,?,?::jsonb,now(),now(),case when ? then now() else null end)",
                name,
                "010-private",
                lat,
                lng,
                status,
                categories,
                deleted);
    }
}

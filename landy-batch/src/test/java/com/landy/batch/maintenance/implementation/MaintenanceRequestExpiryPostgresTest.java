package com.landy.batch.maintenance.implementation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.jpa.repository.config.EnableJpaAuditing;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.landy.batch.maintenance.implementation.dto.MaintenanceSweepResult;
import com.landy.batch.maintenance.infra.batch.persistence.MaintenanceExpiryCandidateRepository;
import com.landy.batch.maintenance.infra.batch.persistence.MaintenancePhotoCleanupTarget;
import com.landy.core.fixture.MaintenanceEntityFixtures;
import com.landy.core.fixture.SharedPostgres;
import com.landy.core.maintenance.domain.entity.MaintenanceQuote;
import com.landy.core.maintenance.domain.entity.MaintenanceRequest;
import com.landy.core.maintenance.domain.type.MaintenanceCategory;
import com.landy.core.maintenance.domain.type.MaintenanceCloseReason;
import com.landy.core.maintenance.domain.type.MaintenanceQuoteStatus;
import com.landy.core.maintenance.domain.type.MaintenanceRequestStatus;
import com.landy.core.maintenance.domain.type.MaintenanceTiming;
import com.landy.core.maintenance.domain.vo.MaintenanceDraftData;
import com.landy.core.maintenance.implementation.MaintenancePhotoManager;
import com.landy.core.maintenance.implementation.MaintenanceRequestManager;
import com.landy.core.maintenance.infra.persistence.MaintenanceQuoteRepository;
import com.landy.core.maintenance.infra.persistence.MaintenanceRequestRepository;
import com.landy.core.maintenance.infra.persistence.MaintenanceVendorRepository;
import com.landy.core.rental.property.domain.entity.Property;
import com.landy.core.rental.property.infra.persistence.PropertyRepository;
import com.landy.core.user.domain.entity.User;
import com.landy.core.user.domain.type.OAuthProvider;
import com.landy.core.user.domain.type.UserStatus;
import com.landy.core.user.infra.persistence.UserRepository;

/** 정기 만료의 후보 조회·항목별 커밋·재시도와 마감 결과를 실제 PostgreSQL에서 검증한다. */
@Testcontainers(disabledWithoutDocker = true)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@org.springframework.test.context.ActiveProfiles("test")
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        classes = MaintenanceRequestExpiryPostgresTest.App.class,
        properties = {
            "spring.config.import=classpath:landy-runtime.yml,classpath:landy-test.yml",
            "spring.flyway.enabled=true",
            "spring.jpa.hibernate.ddl-auto=validate"
        })
class MaintenanceRequestExpiryPostgresTest {

    static final SharedPostgres.Database POSTGRES = SharedPostgres.newDatabase();

    static final LocalDateTime NOW = LocalDateTime.of(2026, 9, 17, 14, 0);

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        r.add("spring.datasource.username", POSTGRES::getUsername);
        r.add("spring.datasource.password", POSTGRES::getPassword);
        r.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
    }

    @Autowired
    MaintenanceRequestExpiryWriter maintenanceRequestExpiryWriter;

    @Autowired
    MaintenanceExpiryCandidateRepository candidates;

    @Autowired
    MaintenanceRequestRepository requests;

    @Autowired
    MaintenanceQuoteRepository quotes;

    @Autowired
    MaintenanceVendorRepository vendors;

    @Autowired
    UserRepository users;

    @Autowired
    PlatformTransactionManager manager;

    @Autowired
    JdbcTemplate jdbc;

    Long owner;
    List<Long> vendorIds;

    @BeforeEach
    void setup() {
        TransactionTemplate tx = new TransactionTemplate(manager);
        owner = tx.execute(s -> users.save(User.builder()
                        .email(UUID.randomUUID() + "@expiry.test")
                        .provider(OAuthProvider.GOOGLE)
                        .userStatus(UserStatus.VERIFIED)
                        .build())
                .getUserId());
        vendorIds = tx.execute(s -> List.of(
                vendors.save(MaintenanceEntityFixtures.activeVendor("업체 가", List.of(MaintenanceCategory.CLEANING)))
                        .getVendorId(),
                vendors.save(MaintenanceEntityFixtures.activeVendor("업체 나", List.of(MaintenanceCategory.CLEANING)))
                        .getVendorId()));
    }

    @Test
    void candidateQueryUsesThePlannedCutoffActiveStatusesAndIdCursor() {
        Long overdue = submittedRequest(NOW.minusDays(3));
        Long open = submittedRequest(NOW.minusDays(3));
        Long closed = submittedRequest(NOW.minusDays(3));
        Long deleted = submittedRequest(NOW.minusDays(3));
        jdbc.update(
                "update maintenance_requests set closes_at=? where request_id in (?,?,?)",
                NOW,
                overdue,
                closed,
                deleted);
        jdbc.update("update maintenance_requests set closes_at=? where request_id=?", NOW.plusSeconds(1), open);
        jdbc.update("update maintenance_requests set status='CLOSED' where request_id=?", closed);
        jdbc.update("update maintenance_requests set deleted_at=? where request_id=?", NOW, deleted);

        assertThat(candidates.findExpiredRequestIds(NOW, overdue - 1, PageRequest.of(0, 50)))
                .containsExactly(overdue);
        assertThat(candidates.findExpiredRequestIds(NOW, overdue, PageRequest.of(0, 50)))
                .isEmpty();
        assertThat(candidates.findExpiredRequestIds(NOW.plusSeconds(1), overdue - 1, PageRequest.of(0, 1)))
                .containsExactly(overdue);
    }

    @Test
    void delayedUndeliveredRequestExpiresAtPlannedTimeAndClearsPublicProcessing() {
        Long expiredId = submittedRequest(NOW.minusDays(3));
        // 이틀 전 운영자가 첫 전달 전에 공통 기한을 지금으로 늘린 지연 처리를 요청과 한 업체에 기록한 상태다.
        jdbc.update(
                "update maintenance_requests set closes_at=?, processing_status='DELAYED', processing_reason='사전 확인',"
                        + " processing_updated_at=?, processing_closes_at=?, processing_updated_by_user_id=70"
                        + " where request_id=?",
                NOW,
                NOW.minusDays(2),
                NOW,
                expiredId);
        jdbc.update(
                "update maintenance_quotes set processing_status='DELAYED', processing_reason='사전 확인',"
                        + " processing_updated_at=?, processing_closes_at=?, processing_updated_by_user_id=70"
                        + " where request_id=? and vendor_id=?",
                NOW.minusDays(2),
                NOW,
                expiredId,
                vendorIds.getFirst());
        jdbc.update(
                "update maintenance_quotes set processing_status=null where request_id=? and vendor_id=?",
                expiredId,
                vendorIds.getLast());
        assertThat(candidates.findExpiredRequestIds(NOW, 0L, PageRequest.of(0, 50)))
                .contains(expiredId);

        maintenanceRequestExpiryWriter.expire(expiredId, NOW);

        MaintenanceRequest expired = requests.findById(expiredId).orElseThrow();
        assertThat(expired.getStatus()).isEqualTo(MaintenanceRequestStatus.CLOSED);
        assertThat(expired.getCloseReason()).isEqualTo(MaintenanceCloseReason.DEADLINE);
        assertThat(expired.getClosedAt()).isEqualTo(NOW);
        assertThat(expired.getProcessingStatus()).isNull();
        assertThat(expired.getProcessingReason()).isNull();
        assertThat(expired.getProcessingUpdatedAt()).isNull();
        assertThat(quotes.findByRequestIdAndDeletedAtIsNullOrderByQuoteIdAsc(expiredId))
                .allSatisfy(q -> {
                    assertThat(q.getStatus()).isEqualTo(MaintenanceQuoteStatus.EXPIRED);
                    assertThat(q.getSentAt()).isNull();
                    assertThat(q.getProcessingStatus()).isNull();
                    assertThat(q.getProcessingReason()).isNull();
                    assertThat(q.getProcessingUpdatedAt()).isNull();
                });
        // 관리자 처리 입력 기한·기록자는 처리 상태가 있을 때만 의미가 있어 정기 만료가 지우지 않는다.
        assertThat(jdbc.queryForObject(
                        "select processing_updated_by_user_id from maintenance_requests where request_id=?",
                        Long.class,
                        expiredId))
                .isEqualTo(70L);
        assertThat(candidates.findExpiredRequestIds(NOW, 0L, PageRequest.of(0, 50)))
                .doesNotContain(expiredId);
    }

    @Test
    void keysetExpiryCommitsLaterPagesWhileFirstRequestFailsAndRetriesOnlyRemainingRows() {
        TransactionTemplate transaction = new TransactionTemplate(manager);
        LocalDateTime deadline = NOW.minusHours(1);
        List<Long> expiredIds = new ArrayList<>();
        for (int index = 0; index < 51; index++) expiredIds.add(submittedRequest(NOW.minusDays(3)));
        jdbc.update(
                "update maintenance_requests set closes_at=? where request_id between ? and ?",
                deadline,
                expiredIds.getFirst(),
                expiredIds.getLast());
        AtomicBoolean failing = new AtomicBoolean(true);
        List<Long> attemptedIds = new ArrayList<>();
        MaintenanceRequestExpiryWriter fallibleWriter = mock(MaintenanceRequestExpiryWriter.class);
        doAnswer(invocation -> {
                    Long candidateId = invocation.getArgument(0);
                    LocalDateTime cutoff = invocation.getArgument(1);
                    attemptedIds.add(candidateId);
                    transaction.executeWithoutResult(status -> {
                        maintenanceRequestExpiryWriter.expire(candidateId, cutoff);
                        if (candidateId.equals(expiredIds.getFirst()) && failing.get())
                            throw new IllegalStateException("first request rolls back");
                    });
                    return null;
                })
                .when(fallibleWriter)
                .expire(anyLong(), any());
        MaintenanceExpiryProcessor processor =
                new MaintenanceExpiryProcessor(new MaintenanceExpiryReader(candidates), fallibleWriter);
        // Earlier test rows are outside this fixture's ID range; the batch itself starts at zero.
        long beforeFixtureId = expiredIds.getFirst() - 1;

        MaintenanceSweepResult first = processor.expireBatch(NOW, beforeFixtureId, 50);
        MaintenanceSweepResult last = processor.expireBatch(NOW, first.lastId(), 50);

        assertThat(first).isEqualTo(MaintenanceSweepResult.of(expiredIds.get(49), 50, 49, 1, true));
        assertThat(last).isEqualTo(MaintenanceSweepResult.of(expiredIds.getLast(), 1, 1, 0, false));
        assertThat(attemptedIds).containsExactlyElementsOf(expiredIds);
        assertThat(requests.findById(expiredIds.getFirst()).orElseThrow().getStatus())
                .isEqualTo(MaintenanceRequestStatus.SUBMITTED);
        assertThat(requests.findAllById(expiredIds.subList(1, 51))).allSatisfy(request -> {
            assertThat(request.getStatus()).isEqualTo(MaintenanceRequestStatus.CLOSED);
            assertThat(request.getClosedAt()).isEqualTo(deadline);
        });

        failing.set(false);
        assertThat(processor.expireBatch(NOW, beforeFixtureId, 50))
                .isEqualTo(MaintenanceSweepResult.of(expiredIds.getFirst(), 1, 1, 0, false));
        assertThat(processor.expireBatch(NOW, beforeFixtureId, 50).attempted()).isZero();
    }

    private Long submittedRequest(LocalDateTime submittedAt) {
        return new TransactionTemplate(manager).execute(status -> {
            MaintenanceRequest request = MaintenanceRequest.createDraft(
                    owner,
                    new MaintenanceDraftData(
                            null,
                            "서울",
                            null,
                            null,
                            null,
                            MaintenanceCategory.CLEANING,
                            "일일 정리 후보입니다",
                            MaintenanceTiming.ASAP,
                            vendorIds));
            request.submit(submittedAt);
            Long id = requests.save(request).getRequestId();
            vendorIds.forEach(vendorId -> quotes.save(MaintenanceQuote.createPending(id, vendorId, "업체")));
            return id;
        });
    }

    @SpringBootConfiguration
    @EnableAutoConfiguration
    @EnableJpaAuditing
    @EntityScan(
            basePackageClasses = {
                MaintenanceRequest.class,
                MaintenancePhotoCleanupTarget.class,
                User.class,
                Property.class
            })
    @EnableJpaRepositories(
            basePackageClasses = {
                MaintenanceRequestRepository.class,
                MaintenanceExpiryCandidateRepository.class,
                UserRepository.class,
                PropertyRepository.class
            })
    @Import({MaintenanceRequestManager.class, MaintenanceRequestExpiryWriter.class})
    static class App {

        @Bean
        Clock clock() {
            return Clock.fixed(NOW.atZone(ZoneId.of("Asia/Seoul")).toInstant(), ZoneId.of("Asia/Seoul"));
        }

        @Bean
        MaintenancePhotoManager photoMetadata() {
            return mock(MaintenancePhotoManager.class);
        }
    }
}

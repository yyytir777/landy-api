package com.landy.admin.infra.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import org.hibernate.SessionFactory;
import org.hibernate.cfg.Configuration;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.repository.support.JpaRepositoryFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.AbstractDataSource;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.landy.admin.application.AdminContractDocumentService;
import com.landy.admin.application.dto.AdminAlimtalkListResponse;
import com.landy.admin.application.dto.AdminAlimtalkSearchCriteria;
import com.landy.admin.application.dto.AdminAlimtalkSummary;
import com.landy.admin.application.dto.AdminContractDocumentListResponse;
import com.landy.admin.application.dto.AdminContractDocumentResponse;
import com.landy.admin.application.dto.AdminContractDocumentSearchCriteria;
import com.landy.admin.application.dto.AdminNotificationListResponse;
import com.landy.admin.application.dto.AdminNotificationSearchCriteria;
import com.landy.admin.application.dto.AdminNotificationSummary;
import com.landy.admin.application.dto.AdminOutboxListResponse;
import com.landy.admin.application.dto.AdminOutboxSearchCriteria;
import com.landy.admin.application.dto.AdminOutboxSummary;
import com.landy.admin.domain.entity.AdminAlimtalk;
import com.landy.admin.domain.entity.AdminAlimtalkOutbox;
import com.landy.admin.domain.entity.AdminNotification;
import com.landy.admin.domain.entity.AdminNotificationOutbox;
import com.landy.admin.domain.type.AdminAlimtalkRecipientType;
import com.landy.admin.domain.type.AdminAlimtalkStatus;
import com.landy.admin.domain.type.AdminAlimtalkTrigger;
import com.landy.admin.domain.type.AdminAlimtalkType;
import com.landy.admin.domain.type.AdminNotificationDeliveryStatus;
import com.landy.admin.domain.type.AdminNotificationType;
import com.landy.admin.fixture.AdminNotifyRows;
import com.landy.admin.fixture.AdminPostgresFlywayTestFixture;
import com.landy.admin.fixture.AdminSharedPostgres;
import com.landy.admin.fixture.AdminUserRows;
import com.landy.admin.global.exception.AdminErrorCode;
import com.landy.admin.global.exception.AdminException;
import com.landy.admin.implementation.AdminAlimtalkReader;
import com.landy.admin.implementation.AdminContractDocumentReader;
import com.landy.admin.implementation.AdminNotificationReader;
import com.landy.admin.implementation.AdminOperationalDisplayReader;
import com.landy.contractocr.domain.entity.ContractOcrDocument;

/** 실제 PostgreSQL에서 새 조건을 pagination/count 전에 적용하고 기존 soft delete·최신 시도·대기 순서를 보존한다. */
@Testcontainers(disabledWithoutDocker = true)
class AdminOperationalSearchRepositoryPostgresTest {
    private static final AdminSharedPostgres.Database POSTGRES = AdminSharedPostgres.newDatabase();

    private static final LocalDate DAY = LocalDate.of(2026, 10, 5);
    private static final LocalDateTime NOW = DAY.atTime(9, 0);
    private static final LocalDate TARGET = LocalDate.of(2026, 9, 10);
    private static final LocalDateTime START = DAY.atStartOfDay();
    private static final LocalDateTime LAST = START.plusDays(1).minusNanos(1000);
    private static SessionFactory factory;
    private DriverManagerDataSource original;
    private JdbcTemplate jdbc;
    private int notificationTargetOffset;
    private int alimtalkTargetOffset;
    private CountingDataSource dataSource;
    private AdminOperationalDisplayReader display;

    @BeforeAll
    static void migrateSchema() {
        AdminPostgresFlywayTestFixture.configure()
                .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .locations("classpath:db/migration")
                .load()
                .migrate();
        factory = createSessionFactory();
    }

    @AfterAll
    static void closeFactory() {
        if (factory != null) factory.close();
    }

    @BeforeEach
    void setup() {
        notificationTargetOffset = 0;
        alimtalkTargetOffset = 0;
        original = new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        dataSource = new CountingDataSource(original);
        jdbc = new JdbcTemplate(original);
        display = new AdminOperationalDisplayReader(new AdminOperationalIdentityQueryRepository(dataSource));
        new TransactionTemplate(new DataSourceTransactionManager(original)).executeWithoutResult(status -> {
            for (String table : List.of(
                    "alimtalk_outbox",
                    "alimtalks",
                    "notification_outbox",
                    "notifications",
                    "contract_documents",
                    "batch_job_execution_params",
                    "batch_job_execution_context",
                    "batch_step_execution_context",
                    "batch_step_execution",
                    "batch_job_execution",
                    "batch_job_instance",
                    "tenants",
                    "rooms",
                    "properties",
                    "users")) {
                jdbc.update("DELETE FROM " + table);
            }
        });
    }

    @Test
    void notificationTitleIsLiteralCaseInsensitiveAndDateAndIdentityFiltersPrecedeCountAndPaging() {
        long first = notification("Quarter 50%_! warning", START, null);
        long last = notification("quarter 50%_! warning", LAST, null);
        notification("quarter 50XX warning", START, null);
        notification("quarter 50%_! warning", START.plusDays(1), null);
        notification("quarter 50%_! warning", START, START);
        factory.inTransaction(session -> {
            AdminNotificationReader reader = new AdminNotificationReader(
                    new JpaRepositoryFactory(session).getRepository(AdminNotificationOutboxQueryRepository.class),
                    new JpaRepositoryFactory(session).getRepository(AdminNotificationQueryRepository.class));
            AdminNotificationSearchCriteria search =
                    new AdminNotificationSearchCriteria(null, 12L, "50%_!", DAY, DAY, TARGET, TARGET.plusDays(4));
            Page<AdminNotification> page =
                    reader.findNotifications(11L, AdminNotificationType.DUE, false, search, PageRequest.of(0, 1));
            assertThat(page.getTotalElements()).isEqualTo(2);
            assertThat(page.getContent())
                    .extracting(AdminNotification::getNotificationId)
                    .containsExactly(last);
            assertThat(reader.findNotifications(11L, null, null, search, PageRequest.of(1, 1))
                            .getContent())
                    .extracting(AdminNotification::getNotificationId)
                    .containsExactly(first);
            assertThat(reader.findNotifications(
                                    null,
                                    null,
                                    null,
                                    new AdminNotificationSearchCriteria(first, null, null, null, null, null, null),
                                    PageRequest.of(0, 20))
                            .getContent())
                    .extracting(AdminNotification::getNotificationId)
                    .containsExactly(first);
            assertThat(reader.findNotifications(99L, null, null, search, PageRequest.of(0, 1))
                            .getTotalElements())
                    .isZero();
        });
    }

    @Test
    void outboxFiltersActualSentAndLastAttemptTimesAndExcludesNullTimesAndDeletedRows() {
        long first = outbox(77, 9, START, START, null);
        long last = outbox(77, 9, LAST, LAST, null);
        outbox(77, 9, START.plusDays(1), START, null);
        outbox(77, 9, START, START.plusDays(1), null);
        outbox(77, 9, START, null, null);
        outbox(77, 10, START, START, null);
        outbox(78, 9, START, START, null);
        outbox(77, 9, START, START, START);
        factory.inTransaction(session -> {
            AdminNotificationReader reader = new AdminNotificationReader(
                    new JpaRepositoryFactory(session).getRepository(AdminNotificationOutboxQueryRepository.class),
                    new JpaRepositoryFactory(session).getRepository(AdminNotificationQueryRepository.class));
            AdminOutboxSearchCriteria search = new AdminOutboxSearchCriteria(77L, 9L, DAY, DAY, DAY, DAY);
            Page<AdminNotificationOutbox> page =
                    reader.findOutboxes(11L, AdminNotificationDeliveryStatus.SENT, null, search, PageRequest.of(0, 1));
            assertThat(page.getTotalElements()).isEqualTo(2);
            assertThat(page.getContent())
                    .extracting(AdminNotificationOutbox::getNotificationOutboxEventId)
                    .containsExactly(last);
            assertThat(reader.findOutboxes(11L, null, null, search, PageRequest.of(1, 1))
                            .getContent())
                    .extracting(AdminNotificationOutbox::getNotificationOutboxEventId)
                    .containsExactly(first);
        });
    }

    @Test
    void alimtalkSearchUsesLatestActiveMessageAndOriginalRequestedTimeWithoutChangingTargetDates() {
        long id = alimtalk(START);
        long old = AdminNotifyRows.insertAlimtalkAttempt(jdbc, id, AdminAlimtalkStatus.FAILED);
        jdbc.update("UPDATE alimtalk_outbox SET message_id='old-message' WHERE alimtalk_outbox_event_id=?", old);
        long latest = AdminNotifyRows.insertAlimtalkAttempt(jdbc, id, AdminAlimtalkStatus.SENT);
        jdbc.update(
                "UPDATE alimtalk_outbox SET message_id='new-message', updated_at=? WHERE alimtalk_outbox_event_id=?",
                time(START.plusDays(10)),
                latest);
        long deleted = AdminNotifyRows.insertAlimtalkAttempt(jdbc, id, AdminAlimtalkStatus.FAILED);
        jdbc.update(
                "UPDATE alimtalk_outbox SET message_id='deleted-message', deleted_at=? WHERE alimtalk_outbox_event_id=?",
                time(START),
                deleted);
        long noAttempt = alimtalk(LAST);
        alimtalk(START.plusDays(1));
        long removed = alimtalk(START);
        jdbc.update("UPDATE alimtalks SET deleted_at=? WHERE alimtalk_id=?", time(START), removed);
        factory.inTransaction(session -> {
            AdminAlimtalkReader reader = new AdminAlimtalkReader(
                    null, new JpaRepositoryFactory(session).getRepository(AdminAlimtalkQueryRepository.class), null);
            var selected = reader.getAlimtalks(
                    11L,
                    12L,
                    null,
                    null,
                    AdminAlimtalkStatus.SENT,
                    TARGET,
                    TARGET,
                    new AdminAlimtalkSearchCriteria(id, " new-message ", DAY, DAY),
                    PageRequest.of(0, 1));
            assertThat(selected.totalElements()).isEqualTo(1);
            assertThat(selected.alimtalks()).singleElement().satisfies(row -> {
                assertThat(row.alimtalkId()).isEqualTo(id);
                assertThat(row.messageId()).isEqualTo("new-message");
                assertThat(row.requestedAt()).isEqualTo(START);
            });
            assertThat(reader.getAlimtalks(
                                    null,
                                    null,
                                    null,
                                    null,
                                    null,
                                    null,
                                    null,
                                    new AdminAlimtalkSearchCriteria(id, "old-message", null, null),
                                    PageRequest.of(0, 20))
                            .totalElements())
                    .isZero();
            assertThat(reader.getAlimtalks(
                                    null,
                                    null,
                                    null,
                                    null,
                                    null,
                                    null,
                                    null,
                                    new AdminAlimtalkSearchCriteria(id, "deleted-message", null, null),
                                    PageRequest.of(0, 20))
                            .totalElements())
                    .isZero();
            var all = reader.getAlimtalks(
                    11L,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    new AdminAlimtalkSearchCriteria(null, null, DAY, DAY),
                    PageRequest.of(0, 1));
            assertThat(all.totalElements()).isEqualTo(2);
            var noAttemptResult = reader.getAlimtalks(
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    new AdminAlimtalkSearchCriteria(noAttempt, null, DAY, DAY),
                    PageRequest.of(0, 20));
            assertThat(noAttemptResult.alimtalks())
                    .singleElement()
                    .satisfies(row -> assertThat(row.status()).isEqualTo(AdminAlimtalkStatus.READY));
        });
    }

    @Test
    void pendingDocumentsPreserveOldestFirstAnalysisGateUploadScopeAndSoftDeleteWithNewDateFilters() {
        UUID upload = UUID.randomUUID();
        UUID first = document(upload, "PENDING", "QUEUED", null, START, LAST, null);
        UUID last = document(upload, "PENDING", "REVIEW_REQUIRED", null, LAST, LAST, null);
        document(upload, "PENDING", "UPLOADING", null, START, LAST, null);
        document(upload, "PENDING", "QUEUED", null, START, LAST, START);
        document(UUID.randomUUID(), "PENDING", "QUEUED", null, START, LAST, null);
        document(upload, "PENDING", "QUEUED", null, START.plusDays(1), LAST, null);
        factory.inTransaction(session -> {
            AdminContractDocumentReader reader = new AdminContractDocumentReader(
                    null,
                    new JpaRepositoryFactory(session).getRepository(AdminContractOcrDocumentQueryRepository.class));
            AdminContractDocumentSearchCriteria search =
                    new AdminContractDocumentSearchCriteria(11L, 22L, null, null, DAY, DAY, DAY, DAY);
            var page = reader.getUploadDocuments("PENDING", upload, search, 0, 1);
            assertThat(page.totalElements()).isEqualTo(2);
            assertThat(page.documents()).extracting(row -> row.documentId()).containsExactly(first.toString());
            assertThat(reader.getUploadDocuments("PENDING", null, search, 0, 20).totalElements())
                    .isEqualTo(3);
            assertThat(reader.getUploadDocuments("PENDING", upload, search, 1, 1)
                            .documents())
                    .extracting(row -> row.documentId())
                    .containsExactly(last.toString());
            assertThat(reader.getUploadDocuments(
                                    "PENDING",
                                    upload,
                                    new AdminContractDocumentSearchCriteria(
                                            99L, null, null, null, null, null, null, null),
                                    0,
                                    20)
                            .totalElements())
                    .isZero();
            assertThat(reader.getUploadDocuments(
                                    "PENDING",
                                    upload,
                                    new AdminContractDocumentSearchCriteria(
                                            null, 99L, null, null, null, null, null, null),
                                    0,
                                    20)
                            .totalElements())
                    .isZero();
        });
    }

    @Test
    void completedDocumentsMapRejectedToDiscardedFilterTenantAndKeepRecentFirstWithoutPendingAnalysisGate() {
        UUID upload = UUID.randomUUID();
        UUID early = document(upload, "REGISTERED", "UPLOADING", 33L, START, START, null);
        UUID late = document(upload, "REGISTERED", "QUEUED", 33L, START, LAST, null);
        UUID rejected = document(upload, "DISCARDED", "QUEUED", null, START, LAST, null);
        document(upload, "REGISTERED", "QUEUED", 33L, START, START.plusDays(1), null);
        document(upload, "REGISTERED", "QUEUED", 33L, START, START, START);
        factory.inTransaction(session -> {
            AdminContractDocumentReader reader = new AdminContractDocumentReader(
                    null,
                    new JpaRepositoryFactory(session).getRepository(AdminContractOcrDocumentQueryRepository.class));
            AdminContractDocumentSearchCriteria registered =
                    new AdminContractDocumentSearchCriteria(11L, 22L, 33L, "REGISTERED", DAY, DAY, DAY, DAY);
            var page = reader.getUploadDocuments("COMPLETED", upload, registered, 0, 1);
            assertThat(page.totalElements()).isEqualTo(2);
            assertThat(page.documents()).extracting(row -> row.documentId()).containsExactly(late.toString());
            assertThat(reader.getUploadDocuments("COMPLETED", upload, registered, 1, 1)
                            .documents())
                    .extracting(row -> row.documentId())
                    .containsExactly(early.toString());
            AdminContractDocumentSearchCriteria discarded =
                    new AdminContractDocumentSearchCriteria(null, null, null, "REJECTED", null, null, DAY, DAY);
            assertThat(reader.getUploadDocuments("COMPLETED", upload, discarded, 0, 20)
                            .documents())
                    .extracting(row -> row.documentId())
                    .containsExactly(rejected.toString());
            assertThat(reader.getUploadDocuments("PENDING", upload, discarded, 0, 20)
                            .totalElements())
                    .isZero();
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"PENDING", "COMPLETED"})
    void sameTimestampDocumentsKeepStableIdOrderAcrossSingleRowPages(String status) {
        boolean pending = status.equals("PENDING");
        UUID upload = UUID.randomUUID();
        List<UUID> inserted = new java.util.ArrayList<>();
        for (int index = 0; index < 4; index++) {
            inserted.add(document(
                    upload, pending ? "PENDING" : "REGISTERED", "QUEUED", pending ? null : 33L, START, LAST, null));
        }
        document(upload, pending ? "PENDING" : "REGISTERED", "QUEUED", pending ? null : 33L, START, LAST, START);
        document(
                UUID.randomUUID(),
                pending ? "PENDING" : "REGISTERED",
                "QUEUED",
                pending ? null : 33L,
                START,
                LAST,
                null);
        UUID nonmatching = document(
                upload, pending ? "PENDING" : "DISCARDED", pending ? "UPLOADING" : "QUEUED", null, START, LAST, null);
        // The dedicated test container's heap and document_index order deliberately oppose the requested ID order.
        // Timestamp-only LIMIT queries must not accidentally pass because insertion order happened to match.
        jdbc.update("UPDATE contract_documents SET document_index=document_index+100 WHERE job_public_id=?", upload);
        for (int index = 0; index < inserted.size(); index++) {
            jdbc.update(
                    "UPDATE contract_documents SET document_index=? WHERE document_public_id=?",
                    pending ? inserted.size() - 1 - index : index,
                    inserted.get(index));
        }
        jdbc.execute("DROP INDEX IF EXISTS admin_operational_doc_tie_id");
        try {
            jdbc.execute("CREATE INDEX admin_operational_doc_tie_id ON contract_documents(contract_ocr_document_id "
                    + (pending ? "DESC" : "ASC") + ")");
            jdbc.execute("CLUSTER contract_documents USING admin_operational_doc_tie_id");
            List<String> expected = inserted.stream()
                    .map(UUID::toString)
                    .collect(java.util.stream.Collectors.toCollection(java.util.ArrayList::new));
            if (!pending) java.util.Collections.reverse(expected);
            factory.inTransaction(session -> {
                AdminContractDocumentReader reader = new AdminContractDocumentReader(
                        null,
                        new JpaRepositoryFactory(session).getRepository(AdminContractOcrDocumentQueryRepository.class));
                AdminContractDocumentSearchCriteria search = new AdminContractDocumentSearchCriteria(
                        11L, 22L, null, pending ? null : "REGISTERED", DAY, DAY, DAY, DAY);
                List<String> found = new java.util.ArrayList<>();
                for (int page = 0; page < expected.size(); page++) {
                    var result = reader.getUploadDocuments(status, upload, search, page, 1);
                    assertThat(result.totalElements()).isEqualTo(4);
                    assertThat(result.page()).isEqualTo(page);
                    assertThat(result.documents()).hasSize(1);
                    found.add(result.documents().getFirst().documentId());
                }
                assertThat(found).containsExactlyElementsOf(expected).doesNotHaveDuplicates();
                assertThat(reader.getUploadDocuments(status, upload, search, 4, 1)
                                .documents())
                        .isEmpty();
                assertThat(reader.getUploadDocuments(status, upload, search, 4, 1)
                                .totalElements())
                        .isEqualTo(4);
                // The new document HTTP service must retain the tie-break even when every optional filter is absent.
                AdminContractDocumentService service =
                        new AdminContractDocumentService(reader, null, null, null, null, null, null);
                List<String> defaultExpected = new java.util.ArrayList<>(expected);
                if (!pending) defaultExpected.addFirst(nonmatching.toString());
                List<String> defaultFound = new java.util.ArrayList<>();
                for (int page = 0; page < defaultExpected.size(); page++) {
                    var result = service.list(status, upload, AdminContractDocumentSearchCriteria.EMPTY, page, 1);
                    assertThat(result.totalElements()).isEqualTo(defaultExpected.size());
                    defaultFound.add(result.documents().getFirst().documentId());
                }
                assertThat(defaultFound)
                        .containsExactlyElementsOf(defaultExpected)
                        .doesNotHaveDuplicates();
            });
        } finally {
            jdbc.execute("DROP INDEX IF EXISTS admin_operational_doc_tie_id");
        }
    }

    @Test
    void notificationAndOutboxDateSortsApplyBeforeEveryPageAndKeepFilteredTotals() {
        long late = notification("Sort late", NOW.plusHours(2), null);
        long early = notification("Sort early", NOW, null);
        long tied = notification("Sort tied", NOW, null);
        notification("Sort deleted", NOW.minusHours(2), NOW);
        long lateOutbox = outbox(late, 1, NOW, NOW, null);
        long earlyOutbox = outbox(early, 2, NOW, NOW, null);
        long tiedOutbox = outbox(tied, 3, NOW, NOW, null);
        jdbc.update(
                "UPDATE notification_outbox SET created_at=? WHERE notification_outbox_event_id=?",
                time(NOW.plusHours(2)),
                lateOutbox);
        jdbc.update(
                "UPDATE notification_outbox SET created_at=? WHERE notification_outbox_event_id IN (?, ?)",
                time(NOW),
                earlyOutbox,
                tiedOutbox);
        factory.inTransaction(session -> {
            var reader = new AdminNotificationReader(
                    new JpaRepositoryFactory(session).getRepository(AdminNotificationOutboxQueryRepository.class),
                    new JpaRepositoryFactory(session).getRepository(AdminNotificationQueryRepository.class));
            List<Long> asc = new ArrayList<>();
            List<Long> desc = new ArrayList<>();
            List<Long> outboxAsc = new ArrayList<>();
            for (int index = 0; index < 3; index++) {
                var ascPage = reader.findNotifications(11L, null, null, PageRequest.of(index, 1, Sort.by("createdAt")));
                var descPage = reader.findNotifications(
                        11L, null, null, PageRequest.of(index, 1, Sort.by(Sort.Direction.DESC, "createdAt")));
                var outboxPage = reader.findOutboxes(11L, null, null, PageRequest.of(index, 1, Sort.by("createdAt")));
                assertThat(ascPage.getTotalElements()).isEqualTo(3);
                assertThat(descPage.getTotalElements()).isEqualTo(3);
                assertThat(outboxPage.getTotalElements()).isEqualTo(3);
                asc.add(ascPage.getContent().getFirst().getNotificationId());
                desc.add(descPage.getContent().getFirst().getNotificationId());
                outboxAsc.add(outboxPage.getContent().getFirst().getNotificationOutboxEventId());
            }
            assertThat(asc).containsExactly(early, tied, late).doesNotHaveDuplicates();
            assertThat(desc).containsExactly(late, tied, early).doesNotHaveDuplicates();
            assertThat(outboxAsc)
                    .containsExactly(earlyOutbox, tiedOutbox, lateOutbox)
                    .doesNotHaveDuplicates();
        });
    }

    @Test
    void alimtalkDateDirectionKeepsEqualTimestampIdsStableAcrossPages() {
        long late = alimtalk(NOW.plusHours(2));
        long early = alimtalk(NOW);
        long tied = alimtalk(NOW);
        factory.inTransaction(session -> {
            var reader = new AdminAlimtalkReader(
                    null, new JpaRepositoryFactory(session).getRepository(AdminAlimtalkQueryRepository.class), null);
            List<Long> asc = new ArrayList<>();
            List<Long> desc = new ArrayList<>();
            for (int index = 0; index < 3; index++) {
                var ascPage = reader.getAlimtalks(
                        11L, null, null, null, null, null, null, PageRequest.of(index, 1, Sort.by("createdAt")));
                var descPage = reader.getAlimtalks(
                        11L,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        PageRequest.of(index, 1, Sort.by(Sort.Direction.DESC, "createdAt")));
                assertThat(ascPage.totalElements()).isEqualTo(3);
                assertThat(descPage.totalElements()).isEqualTo(3);
                asc.add(ascPage.alimtalks().getFirst().alimtalkId());
                desc.add(descPage.alimtalks().getFirst().alimtalkId());
            }
            assertThat(asc).containsExactly(early, tied, late);
            assertThat(desc).containsExactly(late, tied, early);
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"PENDING", "COMPLETED"})
    void contractExplicitDirectionOverridesDefaultQueueOrderBeforePaging(String status) {
        UUID upload = UUID.randomUUID();
        String decision = status.equals("PENDING") ? "PENDING" : "REGISTERED";
        String field = status.equals("PENDING") ? "createdAt" : "updatedAt";
        UUID late = document(upload, decision, "REVIEW_REQUIRED", 12L, NOW.plusHours(2), NOW.plusHours(2), null);
        UUID early = document(upload, decision, "REVIEW_REQUIRED", 12L, NOW, NOW, null);
        UUID tied = document(upload, decision, "REVIEW_REQUIRED", 12L, NOW, NOW, null);
        factory.inTransaction(session -> {
            var reader = new AdminContractDocumentReader(
                    null,
                    new JpaRepositoryFactory(session).getRepository(AdminContractOcrDocumentQueryRepository.class));
            List<String> asc = new ArrayList<>();
            List<String> desc = new ArrayList<>();
            for (int index = 0; index < 3; index++) {
                var ascPage = reader.getUploadDocuments(
                        status, upload, AdminContractDocumentSearchCriteria.EMPTY, index, 1, Sort.by(field));
                var descPage = reader.getUploadDocuments(
                        status,
                        upload,
                        AdminContractDocumentSearchCriteria.EMPTY,
                        index,
                        1,
                        Sort.by(Sort.Direction.DESC, field));
                assertThat(ascPage.totalElements()).isEqualTo(3);
                assertThat(descPage.totalElements()).isEqualTo(3);
                asc.add(ascPage.documents().getFirst().documentId());
                desc.add(descPage.documents().getFirst().documentId());
            }
            assertThat(asc).containsExactly(early.toString(), tied.toString(), late.toString());
            assertThat(desc).containsExactly(late.toString(), tied.toString(), early.toString());
        });
    }

    @Test
    void batchFiltersStartedTimeAndExactExecutionBeforePageAndCountIndependentlyOfTargetDate() {
        batch(1, START);
        batch(2, LAST);
        batch(3, START.plusDays(1));
        batch(4, null);
        AdminBatchExecutionQueryRepository repository = new AdminBatchExecutionQueryRepository(dataSource);
        var page = repository.findPage(
                "searchJob", "COMPLETED", null, TARGET, TARGET, null, START, START.plusDays(1), 0, 1);
        assertThat(page).extracting(row -> row.jobExecutionId()).containsExactly(2L);
        assertThat(repository.count("searchJob", "COMPLETED", null, TARGET, TARGET, null, START, START.plusDays(1)))
                .isEqualTo(2);
        assertThat(repository.findPage(null, null, null, null, null, 1L, null, null, 0, 20))
                .extracting(row -> row.jobExecutionId())
                .containsExactly(1L);
        assertThat(repository.findPage(null, null, null, TARGET, TARGET, null, START, START.plusDays(1), 1, 1))
                .extracting(row -> row.jobExecutionId())
                .containsExactly(1L);
        assertThat(repository.findPage(
                        null, null, null, TARGET, TARGET, null, START, START.plusDays(1), 1, 1, Sort.by("startTime")))
                .extracting(row -> row.jobExecutionId())
                .containsExactly(2L);
        assertThat(repository.findPage(null, null, null, TARGET, TARGET, 2, 1, Sort.by("executionId")))
                .extracting(row -> row.jobExecutionId())
                .containsExactly(3L);
        assertThatThrownBy(() -> repository.findPage(
                        null, null, null, null, null, 0, 20, Sort.by("create_time; DROP TABLE batch_job_execution")))
                .isInstanceOf(AdminException.class)
                .extracting("errorCode")
                .isEqualTo(AdminErrorCode.QUERY_PARAM_INVALID);
        assertThat(repository.count(null, null, null, null, null)).isEqualTo(4);
    }

    private long notification(String title, LocalDateTime created, LocalDateTime deleted) {
        long id = jdbc.queryForObject(
                """
                INSERT INTO notifications(user_id, tenant_id, title, content, type, target_date, days_after_due_date,
                    sent_at, is_read, created_at, updated_at)
                VALUES (11, 12, ?, 'body', 'DUE', ?, 0, ?, FALSE, ?, ?)
                RETURNING notification_id
                """,
                Long.class,
                title,
                TARGET.plusDays(notificationTargetOffset++),
                time(START),
                time(created),
                time(created));
        jdbc.update(
                "UPDATE notifications SET created_at=?, deleted_at=? WHERE notification_id=?",
                time(created),
                time(deleted),
                id);
        return id;
    }

    private long outbox(
            long notification, long token, LocalDateTime attempted, LocalDateTime sent, LocalDateTime deleted) {
        long id = AdminNotifyRows.insertPendingOutbox(jdbc, notification, 11L, token, "token");
        jdbc.update(
                "UPDATE notification_outbox SET status='SENT', last_attempted_at=?, sent_at=?, deleted_at=? WHERE notification_outbox_event_id=?",
                time(attempted),
                time(sent),
                time(deleted),
                id);
        return id;
    }

    private long alimtalk(LocalDateTime created) {
        long id = AdminNotifyRows.insertAlimtalk(
                jdbc,
                11L,
                12L,
                AdminAlimtalkType.DUE,
                AdminAlimtalkTrigger.SCHEDULED,
                TARGET.withDayOfMonth(1),
                TARGET.plusDays(alimtalkTargetOffset++),
                100000);
        jdbc.update("UPDATE alimtalks SET created_at=? WHERE alimtalk_id=?", time(created), id);
        return id;
    }

    private UUID document(
            UUID upload,
            String decision,
            String analysis,
            Long tenant,
            LocalDateTime created,
            LocalDateTime updated,
            LocalDateTime deleted) {
        UUID id = UUID.randomUUID();
        Integer index = jdbc.queryForObject(
                "SELECT COALESCE(MAX(document_index), -1)+1 FROM contract_documents WHERE job_public_id=?",
                Integer.class,
                upload);
        jdbc.update("""
                INSERT INTO contract_documents (document_public_id, job_public_id, user_id, property_id, document_index,
                    analysis_status, decision_status, tenant_id, created_at, updated_at, deleted_at)
                VALUES (?, ?, 11, 22, ?, ?, ?, ?, ?, ?, ?)
                """, id, upload, index, analysis, decision, tenant, time(created), time(updated), time(deleted));
        return id;
    }

    private void batch(long id, LocalDateTime started) {
        jdbc.update(
                "INSERT INTO batch_job_instance(job_instance_id, version, job_name, job_key) VALUES (?, 0, 'searchJob', ?)",
                id,
                "key-" + id);
        jdbc.update("""
                INSERT INTO batch_job_execution(job_execution_id, version, job_instance_id, create_time, start_time, status, exit_code)
                VALUES (?, 0, ?, ?, ?, 'COMPLETED', 'COMPLETED')
                """, id, id, time(START), time(started));
        jdbc.update("""
                INSERT INTO batch_job_execution_params(job_execution_id, parameter_name, parameter_type, parameter_value, identifying)
                VALUES (?, 'targetDate', 'java.time.LocalDate', ?, 'Y')
                """, id, TARGET.toString());
    }

    private static Timestamp time(LocalDateTime value) {
        return value == null ? null : Timestamp.valueOf(value);
    }

    private static SessionFactory createSessionFactory() {
        return new Configuration()
                .addAnnotatedClass(AdminNotification.class)
                .addAnnotatedClass(AdminNotificationOutbox.class)
                .addAnnotatedClass(AdminAlimtalk.class)
                .addAnnotatedClass(AdminAlimtalkOutbox.class)
                .addAnnotatedClass(ContractOcrDocument.class)
                .setProperty("hibernate.connection.url", POSTGRES.getJdbcUrl())
                .setProperty("hibernate.connection.username", POSTGRES.getUsername())
                .setProperty("hibernate.connection.password", POSTGRES.getPassword())
                .setProperty("hibernate.hbm2ddl.auto", "validate")
                .setProperty("hibernate.jpa_callbacks.enabled", "false")
                .buildSessionFactory();
    }

    @Test
    void fiftyRowsUseBoundedBatchReadsAndRawIdentityWithoutChangingHistoryCountOrOrder() {
        List<AdminNotificationSummary> source = new ArrayList<>();
        List<Long> users = new ArrayList<>();
        List<Long> tenants = new ArrayList<>();
        List<Long> properties = new ArrayList<>();
        List<Long> rooms = new ArrayList<>();
        new TransactionTemplate(new DataSourceTransactionManager(original)).executeWithoutResult(status -> {
            for (int i = 0; i < 50; i++) {
                long user = AdminUserRows.insertUser(jdbc, "operator-" + i + "@example.test", "KAKAO", "VERIFIED", NOW);
                jdbc.update("UPDATE users SET phone=? WHERE user_id=?", "010-0000-" + (9000 + i), user);
                long property = jdbc.queryForObject(
                        "INSERT INTO properties(user_id,name,address,created_at,updated_at) VALUES(?, ?, '테스트 주소', ?, ?) RETURNING property_id",
                        Long.class,
                        user,
                        "건물 " + i,
                        time(),
                        time());
                long room = jdbc.queryForObject(
                        "INSERT INTO rooms(user_id,property_id,name,created_at,updated_at) VALUES(?, ?, ?, ?, ?) RETURNING room_id",
                        Long.class,
                        user,
                        property,
                        "호실 " + i,
                        time(),
                        time());
                long tenant = jdbc.queryForObject(
                        """
                        INSERT INTO tenants(user_id,property_id,room_id,name,phone,rent_price,payment_day,start_date,notify_enabled,created_at,updated_at)
                        VALUES(?, ?, ?, ?, ?, 500000, 5, '2026-01-01', TRUE, ?, ?) RETURNING tenant_id
                        """, Long.class, user, property, room, "임차인 " + i, "010-0000-" + (8000 + i), time(), time());
                source.add(new AdminNotificationSummary(
                        (long) i + 1, user, tenant, AdminNotificationType.CUSTOM, false, "알림 " + i, DAY, NOW));
                users.add(user);
                properties.add(property);
                rooms.add(room);
                tenants.add(tenant);
            }
        });
        dataSource.calls.set(0);
        var one = display.notifications(new AdminNotificationListResponse(List.of(source.getFirst()), 0, 1, 100));
        int smallBudget = dataSource.calls.get();
        dataSource.calls.set(0);
        var many = display.notifications(new AdminNotificationListResponse(source, 1, 50, 100));
        assertThat(dataSource.calls.get()).isLessThanOrEqualTo(smallBudget + 1).isLessThanOrEqualTo(3);
        assertThat(many.totalElements()).isEqualTo(100);
        assertThat(many.page()).isEqualTo(1);
        assertThat(many.notifications())
                .extracting(AdminNotificationSummary::notificationId)
                .containsExactlyElementsOf(source.stream()
                        .map(AdminNotificationSummary::notificationId)
                        .toList());
        assertThat(one.notifications().getFirst().userEmail()).isEqualTo("operator-0@example.test");
        assertThat(many.notifications().getLast().userPhone()).isEqualTo("010-0000-9049");
        assertThat(many.notifications().getLast().tenantName()).isEqualTo("임차인 49");
        assertThat(many.notifications().getLast().tenantPhone()).isEqualTo("010-0000-8049");
        assertThat(many.notifications().getLast().propertyName()).isEqualTo("건물 49");
        assertThat(many.notifications().getLast().roomNumber()).isEqualTo("호실 49");
        jdbc.update("UPDATE users SET deleted_at=? WHERE user_id=?", time(), users.get(0));
        jdbc.update("UPDATE tenants SET deleted_at=? WHERE tenant_id=?", time(), tenants.get(1));
        jdbc.update("UPDATE properties SET deleted_at=? WHERE property_id=?", time(), properties.get(2));
        jdbc.update("UPDATE rooms SET deleted_at=? WHERE room_id=?", time(), rooms.get(3));
        var after = display.notifications(new AdminNotificationListResponse(source, 1, 50, 100));
        assertThat(after.totalElements()).isEqualTo(100);
        assertThat(after.notifications()).hasSize(50);
        assertThat(after.notifications().get(0).userEmail()).isNull();
        assertThat(after.notifications().get(0).userPhone()).isNull();
        assertThat(after.notifications().get(1).tenantId()).isEqualTo(tenants.get(1));
        assertThat(after.notifications().get(1).tenantName()).isNull();
        assertThat(after.notifications().get(1).tenantPhone()).isNull();
        assertThat(after.notifications().get(2).propertyName()).isNull();
        assertThat(after.notifications().get(3).roomNumber()).isNull();
    }

    @Test
    void outboxAddsCurrentNotificationContextWhilePreservingActualSentTimeAndMaskedToken() {
        long user = AdminUserRows.insertUser(jdbc, "outbox@example.test", "KAKAO", "VERIFIED", NOW);
        long notification = AdminNotifyRows.insertNotification(
                jdbc, user, null, AdminNotificationType.CUSTOM, "확인할 알림", "body", DAY);
        jdbc.update("UPDATE notifications SET sent_at=? WHERE notification_id=?", time(), notification);
        factory.inTransaction(session -> {
            AdminNotificationSummary summary =
                    AdminNotificationSummary.from(session.find(AdminNotification.class, notification));
            var notifications = display.notifications(new AdminNotificationListResponse(List.of(summary), 0, 20, 1));
            assertThat(notifications.notifications().getFirst().content()).isEqualTo("body");
            assertThat(notifications.notifications().getFirst().sentAt()).isEqualTo(NOW);
        });
        var source = new AdminOutboxSummary(
                71L,
                user,
                notification,
                88L,
                "masked-token",
                AdminNotificationDeliveryStatus.SENT,
                1,
                NOW,
                NOW.plusMinutes(1),
                null,
                null,
                NOW);
        var response = display.outboxes(new AdminOutboxListResponse(List.of(source), 0, 20, 1));
        var row = response.outboxes().getFirst();
        assertThat(row.notificationTitle()).isEqualTo("확인할 알림");
        assertThat(row.userEmail()).isEqualTo("outbox@example.test");
        assertThat(row.targetDate()).isEqualTo(DAY);
        assertThat(row.sentAt()).isEqualTo(NOW.plusMinutes(1));
        assertThat(row.tokenValue()).isEqualTo("masked-token");
        assertThat(row.tenantName()).isNull();
        jdbc.update("UPDATE notifications SET deleted_at=? WHERE notification_id=?", time(), notification);
        var removed = display.outboxes(new AdminOutboxListResponse(List.of(source), 0, 20, 1))
                .outboxes()
                .getFirst();
        assertThat(removed.notificationId()).isEqualTo(notification);
        assertThat(removed.notificationTitle()).isNull();
        assertThat(removed.targetDate()).isNull();
        assertThat(removed.sentAt()).isEqualTo(NOW.plusMinutes(1));
    }

    @Test
    void userAndTenantRecipientIdsDoNotMixIdentitiesAndOcrUsesItsDocumentProperty() {
        long owner = AdminUserRows.insertUser(jdbc, "owner-context@example.test", "KAKAO", "VERIFIED", NOW);
        long recipient = AdminUserRows.insertUser(jdbc, "receiver-context@example.test", "KAKAO", "VERIFIED", NOW);
        jdbc.update("UPDATE users SET phone='010-0000-7777' WHERE user_id=?", recipient);
        long property = jdbc.queryForObject(
                "INSERT INTO properties(user_id,name,address,created_at,updated_at) VALUES(?, '문서 건물', '문서 주소', ?, ?) RETURNING property_id",
                Long.class,
                owner,
                time(),
                time());
        long tenantProperty = jdbc.queryForObject(
                "INSERT INTO properties(user_id,name,address,created_at,updated_at) VALUES(?, '임차인 건물', '임차인 주소', ?, ?) RETURNING property_id",
                Long.class,
                owner,
                time(),
                time());
        long room = jdbc.queryForObject(
                "INSERT INTO rooms(user_id,property_id,name,created_at,updated_at) VALUES(?, ?, '201', ?, ?) RETURNING room_id",
                Long.class,
                owner,
                tenantProperty,
                time(),
                time());
        jdbc.update("""
                INSERT INTO tenants(tenant_id,user_id,property_id,room_id,name,phone,rent_price,payment_day,start_date,notify_enabled,created_at,updated_at)
                VALUES(?, ?, ?, ?, '서로 다른 임차인', '010-0000-6666', 500000, 5, '2026-01-01', TRUE, ?, ?)
                """, recipient, owner, tenantProperty, room, time(), time());
        jdbc.queryForObject(
                "SELECT setval(pg_get_serial_sequence('tenants','tenant_id'),(SELECT max(tenant_id) FROM tenants))",
                Long.class);
        var tenant = new AdminAlimtalkSummary(
                1L,
                owner,
                AdminAlimtalkRecipientType.TENANT,
                recipient,
                AdminAlimtalkType.DUE,
                AdminAlimtalkTrigger.SCHEDULED,
                AdminAlimtalkStatus.SENT,
                "2026-10",
                DAY,
                500000L,
                "message",
                null,
                NOW,
                NOW);
        var user = new AdminAlimtalkSummary(
                2L,
                owner,
                AdminAlimtalkRecipientType.USER,
                recipient,
                AdminAlimtalkType.DUE,
                AdminAlimtalkTrigger.SCHEDULED,
                AdminAlimtalkStatus.SENT,
                "2026-10",
                DAY,
                500000L,
                "message-user",
                null,
                NOW,
                NOW);
        var result = display.alimtalks(new AdminAlimtalkListResponse(List.of(tenant, user), 0, 20, 2));
        assertThat(result.alimtalks().get(0).tenantName()).isEqualTo("서로 다른 임차인");
        assertThat(result.alimtalks().get(0).recipientPhone()).isEqualTo("010-0000-6666");
        assertThat(result.alimtalks().get(1).tenantName()).isNull();
        assertThat(result.alimtalks().get(1).recipientEmail()).isEqualTo("receiver-context@example.test");
        assertThat(result.alimtalks().get(1).recipientPhone()).isEqualTo("010-0000-7777");
        var document = new AdminContractDocumentResponse(
                "document", "upload", owner, property, "REGISTERED", recipient, NOW, NOW);
        var documents = display.documents(new AdminContractDocumentListResponse(List.of(document), 0, 20, 1));
        assertThat(documents.documents().getFirst().userEmail()).isEqualTo("owner-context@example.test");
        assertThat(documents.documents().getFirst().propertyId()).isEqualTo(property);
        assertThat(documents.documents().getFirst().propertyName()).isEqualTo("문서 건물");
        assertThat(documents.documents().getFirst().propertyAddress()).isEqualTo("문서 주소");
        assertThat(documents.documents().getFirst().tenantName()).isEqualTo("서로 다른 임차인");
        assertThat(documents.documents().getFirst().roomNumber()).isEqualTo("201");
    }

    private static Timestamp time() {
        return Timestamp.valueOf(NOW);
    }

    private static final class CountingDataSource extends AbstractDataSource {
        private final DriverManagerDataSource target;
        private final AtomicInteger calls = new AtomicInteger();

        private CountingDataSource(DriverManagerDataSource target) {
            this.target = target;
        }

        @Override
        public Connection getConnection() throws SQLException {
            return wrap(target.getConnection());
        }

        @Override
        public Connection getConnection(String user, String password) throws SQLException {
            return wrap(target.getConnection(user, password));
        }

        private Connection wrap(Connection connection) {
            return (Connection) Proxy.newProxyInstance(
                    getClass().getClassLoader(), new Class<?>[] {Connection.class}, (proxy, method, args) -> {
                        if (method.getName().equals("prepareStatement")) calls.incrementAndGet();
                        try {
                            return method.invoke(connection, args);
                        } catch (InvocationTargetException exception) {
                            throw exception.getCause();
                        }
                    });
        }
    }
}

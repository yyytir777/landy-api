package com.landy.admin.implementation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.after;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.net.URI;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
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
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Testcontainers;

import tools.jackson.databind.ObjectMapper;

import com.landy.admin.AdminCoreContractApplication;
import com.landy.admin.application.dto.AdminContractPropertySelection;
import com.landy.admin.application.dto.AdminContractPropertyValues;
import com.landy.admin.application.dto.AdminContractRegistrationResult;
import com.landy.admin.global.exception.AdminErrorCode;
import com.landy.admin.global.exception.AdminException;
import com.landy.admin.infra.fcm.AdminFcmClient;
import com.landy.contractocr.application.ContractOcrRecoveryService;
import com.landy.contractocr.application.dto.ContractOcrDraftArtifact;
import com.landy.contractocr.application.dto.ContractOcrDraftValues;
import com.landy.contractocr.application.dto.ContractOcrRegistrationPayload;
import com.landy.contractocr.domain.entity.ContractOcrArtifactReference;
import com.landy.contractocr.global.exception.ContractOcrErrorCode;
import com.landy.contractocr.global.exception.ContractOcrException;
import com.landy.contractocr.implementation.ContractOcrLegacyActionAppender;
import com.landy.contractocr.infra.s3.ContractOcrDraftArtifactReader;
import com.landy.contractocr.infra.s3.ContractOcrPrefixPurger;
import com.landy.contractocr.infra.s3.ContractOcrRetentionTagger;
import com.landy.contractocr.infra.slack.SlackContractOcrLegacyOpsNotifier;
import com.landy.contractocr.infra.slack.SlackContractOcrReviewNotifier;
import com.landy.core.fixture.FirebaseTestConfiguration;
import com.landy.core.fixture.SharedPostgres;
import com.landy.core.notification.implementation.send.PushGateway;
import com.landy.core.rental.contract.application.ContractJobService;
import com.landy.core.rental.contract.application.ContractSourceVerifier;
import com.landy.core.rental.contract.domain.entity.ContractCapacityGate;
import com.landy.core.rental.contract.implementation.ContractDocumentRetryWriter;
import com.landy.core.rental.contract.implementation.ContractRequestHasher;
import com.landy.core.rental.contract.implementation.ContractTenantRegistrationManager;
import com.landy.core.rental.contract.infra.persistence.ContractCapacityGateRepository;
import com.landy.core.rental.contract.infra.s3.ContractArtifactRetentionTagger;
import com.landy.core.rental.contract.infra.s3.ContractPutUploadDescriptorIssuer;
import com.landy.core.rental.contract.infra.s3.ContractStoredDocumentPurger;
import com.landy.core.rental.contract.infra.slack.SlackContractReviewNotifier;
import com.landy.core.rental.property.domain.entity.Property;
import com.landy.core.rental.property.infra.persistence.PropertyRepository;
import com.landy.core.rental.tenant.infra.persistence.TenantRepository;
import com.landy.core.user.domain.entity.User;
import com.landy.core.user.domain.type.OAuthProvider;
import com.landy.core.user.domain.type.UserStatus;
import com.landy.core.user.infra.persistence.UserRepository;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;
import com.landy.usecases.rental.contract.application.dto.CommitContractJobCommand;
import com.landy.usecases.rental.contract.application.dto.CommitContractSourceCommand;
import com.landy.usecases.rental.contract.application.dto.ContractDraftValues;
import com.landy.usecases.rental.contract.application.dto.ContractTenantRegistrationCommand;
import com.landy.usecases.rental.contract.application.dto.ContractUploadDescriptor;
import com.landy.usecases.rental.contract.application.dto.CreateContractDocumentCommand;
import com.landy.usecases.rental.contract.application.dto.CreateContractJobCommand;
import com.landy.usecases.rental.contract.application.dto.CreateContractSourceCommand;
import com.landy.usecases.rental.contract.application.readmodel.ContractDocumentSnapshot;
import com.landy.usecases.rental.contract.application.readmodel.ContractJobSnapshot;
import com.landy.usecases.rental.contract.application.type.ExternalContractDecisionStatus;

/**
 * 관리자가 계약서로 임차인을 등록·재시도한 결과가 사용자 앱의 같은 작업과 같은 행·영수증을 남기고, 서로 남긴 영수증을 그대로
 * 재생하는지 실제 PostgreSQL과 사용자 경로 업무 빈으로 대조한다.
 *
 * <p>같은 입력을 사용자 경로와 관리자 구현에 각각 다른 임대인으로 적용한 뒤 ID·감사 시각을 뺀 행을 비교한다. 배포 전 worker 결과의
 * 자동 등록은 contract-ocr 회수부터 관리자 등록까지 실제로 거친 뒤 사용자 앱 조회로 확인한다.
 */
@SpringBootTest(
        classes = AdminCoreContractApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = {"spring.flyway.enabled=true", "spring.jpa.hibernate.ddl-auto=validate"})
@Import(FirebaseTestConfiguration.class)
@Testcontainers(disabledWithoutDocker = true)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class AdminContractRegistrationCoreContractTest {

    static final SharedPostgres.Database POSTGRES = SharedPostgres.newDatabase();

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private static final LocalDate START = LocalDate.now(SEOUL).minusMonths(4).withDayOfMonth(3);
    private static final Set<String> GENERATED = Set.of(
            "tenant_id",
            "user_id",
            "property_id",
            "room_id",
            "payment_id",
            "tenant_billing_policy_id",
            "notification_id",
            "created_at",
            "updated_at",
            "sent_at");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
    }

    @Autowired
    private UserRepository users;

    @Autowired
    private PropertyRepository properties;

    @Autowired
    private TenantRepository tenants;

    @Autowired
    private ContractCapacityGateRepository gates;

    @Autowired
    private ContractJobService contractJobService;

    @Autowired
    private ContractTenantRegistrationManager contractTenantRegistrationManager;

    @Autowired
    private ContractDocumentRetryWriter contractDocumentRetryWriter;

    @Autowired
    private ContractRequestHasher contractRequestHasher;

    @Autowired
    private AdminContractTenantRegistration adminContractTenantRegistration;

    @Autowired
    private AdminContractRetryRequester adminContractRetryRequester;

    @Autowired
    private ContractOcrLegacyActionAppender contractOcrLegacyActionAppender;

    @Autowired
    private ContractOcrRecoveryService contractOcrRecoveryService;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @Autowired
    private JdbcTemplate jdbc;

    @MockitoBean
    private PushGateway pushGateway;

    @MockitoBean
    private AdminFcmClient adminFcmClient;

    @MockitoBean
    private ContractPutUploadDescriptorIssuer contractPutUploadDescriptorIssuer;

    @MockitoBean
    private ContractSourceVerifier sourceVerifier;

    @MockitoBean
    private ContractArtifactRetentionTagger coreRetentionTagger;

    @MockitoBean
    private ContractStoredDocumentPurger corePurger;

    @MockitoBean
    private ContractOcrRetentionTagger contractOcrRetentionTagger;

    @MockitoBean
    private ContractOcrPrefixPurger contractOcrPurger;

    // 배포 전 worker 결과 draft를 S3 대신 돌려준다.
    @MockitoBean
    private ContractOcrDraftArtifactReader contractOcrDraftArtifactReader;

    @MockitoBean
    private SlackContractOcrLegacyOpsNotifier slackContractOcrLegacyOpsNotifier;

    @MockitoSpyBean
    private SlackContractOcrReviewNotifier slackContractOcrReviewNotifier;

    @MockitoSpyBean
    private SlackContractReviewNotifier coreSlackContractReviewNotifier;

    @BeforeEach
    void setup() {
        if (!gates.existsById(ContractCapacityGate.SINGLETON_ID)) {
            jdbc.update(
                    "insert into contract_capacity_gate (capacity_gate_id, row_version, created_at, updated_at) values (1, 0, current_timestamp, current_timestamp)");
        }
        when(contractPutUploadDescriptorIssuer.issue(anyString(), anyString(), anyLong(), anyString(), any()))
                .thenReturn(ContractUploadDescriptor.ofPut(
                        URI.create("https://storage.example/upload"),
                        Map.of("if-none-match", "*"),
                        Instant.now().plusSeconds(600)));
    }

    @Test
    void omittedApprovalKeepsLegacyReceiptBytesAndApprovedPayloadsMatchAcrossModules() throws Exception {
        Map<String, Object> legacy = new LinkedHashMap<>();
        legacy.put("values", userValues());
        legacy.put("notifyEnabled", true);
        String oldBytes = objectMapper.writeValueAsString(legacy);
        assertThat(objectMapper.writeValueAsString(userCommand())).isEqualTo(oldBytes);
        assertThat(objectMapper.writeValueAsString(adminPayload())).isEqualTo(oldBytes);
        assertThat(objectMapper
                        .readValue(oldBytes, ContractTenantRegistrationCommand.class)
                        .allowContractOverlap())
                .isFalse();
        assertThat(objectMapper
                        .readValue(oldBytes, ContractOcrRegistrationPayload.class)
                        .allowContractOverlap())
                .isFalse();
        assertThat(objectMapper
                        .readValue(
                                oldBytes.substring(0, oldBytes.length() - 1) + ",\"allowContractOverlap\":null}",
                                ContractTenantRegistrationCommand.class)
                        .allowContractOverlap())
                .isFalse();

        ContractTenantRegistrationCommand userApproved =
                new ContractTenantRegistrationCommand(userValues(), true, true);
        ContractOcrRegistrationPayload adminApproved = new ContractOcrRegistrationPayload(adminValues(), true, true);
        assertThat(objectMapper.writeValueAsString(adminApproved))
                .isEqualTo(objectMapper.writeValueAsString(userApproved))
                .contains("\"allowContractOverlap\":true");
        assertThat(contractRequestHasher.hashPayload(userApproved))
                .isNotEqualTo(contractRequestHasher.hashPayload(userCommand()));
    }

    @Test
    void confirmedOverlapRegistersAndReplaysThroughBothContractDocumentPaths() throws Exception {
        Submitted first = submitForReview();
        contractTenantRegistrationManager.register(
                first.userId(), first.jobId(), first.documentId().toString(), "first", userCommand());
        Submitted next = submitForReview(first.userId(), first.propertyId());
        assertThatThrownBy(() -> adminContractTenantRegistration.register(
                        next.userId(), UUID.fromString(next.jobId()), next.documentId(), "next", adminPayload()))
                .isInstanceOf(com.landy.admin.global.exception.AdminException.class)
                .extracting("errorCode")
                .isEqualTo(com.landy.admin.global.exception.AdminErrorCode.TENANT_ROOM_NUMBER_DUPLICATED);
        ContractOcrRegistrationPayload approved = new ContractOcrRegistrationPayload(adminValues(), true, true);
        long tenant = adminContractTenantRegistration
                .register(next.userId(), UUID.fromString(next.jobId()), next.documentId(), "next-approved", approved)
                .tenantId();
        assertThat(contractTenantRegistrationManager
                        .register(
                                next.userId(),
                                next.jobId(),
                                next.documentId().toString(),
                                "next-approved",
                                new ContractTenantRegistrationCommand(userValues(), true, true))
                        .tenantId())
                .isEqualTo(tenant);
        assertThat(count("tenants", first.userId())).isEqualTo(2);
        assertThatThrownBy(() -> contractTenantRegistrationManager.register(
                        next.userId(), next.jobId(), next.documentId().toString(), "next-approved", userCommand()))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.CONTRACT_OCR_IDEMPOTENCY_CONFLICT);
    }

    @Test
    void approvedOverlapKeepsTheSelectedBuildingUpdateAndReplaysWithoutReapplyingIt() {
        Submitted occupied = submitForReview();
        Long firstTenantId = adminContractTenantRegistration
                .register(
                        occupied.userId(),
                        UUID.fromString(occupied.jobId()),
                        occupied.documentId(),
                        "occupied-target",
                        adminPayload())
                .tenantId();
        jdbc.update("update properties set address = '기존 주소' where property_id = ?", occupied.propertyId());
        Long sourceProperty = properties
                .save(Property.create(occupied.userId(), "제출 건물", "제출 주소"))
                .getPropertyId();
        Submitted next = submitForReview(occupied.userId(), sourceProperty);
        AdminContractPropertySelection selection = new AdminContractPropertySelection(
                occupied.propertyId(), new AdminContractPropertyValues("승인한 건물 이름", null), null);

        assertThatThrownBy(() -> adminContractTenantRegistration.register(
                        next.userId(),
                        UUID.fromString(next.jobId()),
                        next.documentId(),
                        "selected-overlap",
                        adminPayload(),
                        selection))
                .isInstanceOf(AdminException.class)
                .extracting("errorCode")
                .isEqualTo(AdminErrorCode.TENANT_ROOM_NUMBER_DUPLICATED);
        Property rejectedProperty = properties.findById(occupied.propertyId()).orElseThrow();
        assertThat(rejectedProperty.getName()).isEqualTo("등록 대조 건물");
        assertThat(rejectedProperty.getAddress()).isEqualTo("기존 주소");
        assertThat(jdbc.queryForObject(
                        "select count(*) from contract_tenant_registration_receipts where document_public_id = ?",
                        Integer.class,
                        next.documentId()))
                .isZero();

        ContractOcrRegistrationPayload approved = new ContractOcrRegistrationPayload(adminValues(), true, true);
        Submitted foreign = submitForReview();
        assertThatThrownBy(() -> adminContractTenantRegistration.register(
                        next.userId(),
                        UUID.fromString(next.jobId()),
                        next.documentId(),
                        "foreign-approved",
                        approved,
                        new AdminContractPropertySelection(foreign.propertyId(), null, null)))
                .isInstanceOf(AdminException.class)
                .extracting("errorCode")
                .isEqualTo(AdminErrorCode.PROPERTY_FORBIDDEN);

        AdminContractRegistrationResult result = adminContractTenantRegistration.register(
                next.userId(),
                UUID.fromString(next.jobId()),
                next.documentId(),
                "selected-overlap",
                approved,
                selection);
        assertThat(result.propertyId()).isEqualTo(occupied.propertyId());
        assertThat(tenants.findById(result.tenantId()).orElseThrow().getPropertyId())
                .isEqualTo(occupied.propertyId());
        assertThat(tenants.findById(result.tenantId()).orElseThrow().getRoomId())
                .isEqualTo(tenants.findById(firstTenantId).orElseThrow().getRoomId());
        Property registeredProperty = properties.findById(occupied.propertyId()).orElseThrow();
        assertThat(registeredProperty.getName()).isEqualTo("승인한 건물 이름");
        assertThat(registeredProperty.getAddress()).isNull();
        assertThat(properties.findById(sourceProperty).orElseThrow().getName()).isEqualTo("제출 건물");
        assertThat(count("tenants", occupied.userId())).isEqualTo(2);
        assertThat(rows("select * from tenant_billing_policies where tenant_id = ?", result.tenantId()))
                .isNotEmpty();
        assertThat(rows("select * from payments where tenant_id = ?", result.tenantId()))
                .isNotEmpty();

        jdbc.update("update properties set name = '후속 건물 수정' where property_id = ?", occupied.propertyId());
        assertThat(adminContractTenantRegistration.register(
                        next.userId(),
                        UUID.fromString(next.jobId()),
                        next.documentId(),
                        "selected-overlap",
                        approved,
                        selection))
                .isEqualTo(result);
        assertThat(properties.findById(occupied.propertyId()).orElseThrow().getName())
                .isEqualTo("후속 건물 수정");
        assertThat(count("tenants", occupied.userId())).isEqualTo(2);
        assertThat(count("properties", occupied.userId())).isEqualTo(2);
        assertThatThrownBy(() -> adminContractTenantRegistration.register(
                        next.userId(),
                        UUID.fromString(next.jobId()),
                        next.documentId(),
                        "selected-overlap",
                        adminPayload(),
                        selection))
                .isInstanceOf(ContractOcrException.class)
                .extracting("errorCode")
                .isEqualTo(ContractOcrErrorCode.CONTRACT_OCR_IDEMPOTENCY_CONFLICT);
        AdminContractPropertySelection changed = new AdminContractPropertySelection(
                occupied.propertyId(), new AdminContractPropertyValues("다른 건물 초안", null), null);
        assertThatThrownBy(() -> adminContractTenantRegistration.register(
                        next.userId(),
                        UUID.fromString(next.jobId()),
                        next.documentId(),
                        "selected-overlap",
                        approved,
                        changed))
                .isInstanceOf(ContractOcrException.class)
                .extracting("errorCode")
                .isEqualTo(ContractOcrErrorCode.CONTRACT_OCR_IDEMPOTENCY_CONFLICT);
    }

    @Test
    void administratorRegistrationWritesTheSameRowsAndReceiptAsTheUserPath() throws Exception {
        Submitted user = submitForReview();
        Submitted admin = submitForReview();
        String key = "manual-register-shared";

        Long userTenantId = contractTenantRegistrationManager
                .register(user.userId(), user.jobId(), user.documentId().toString(), key, userCommand())
                .tenantId();
        AdminContractRegistrationResult adminResult = adminContractTenantRegistration.register(
                admin.userId(), UUID.fromString(admin.jobId()), admin.documentId(), key, adminPayload());

        assertThat(userTenantId).isPositive();
        assertThat(adminResult.tenantId()).isPositive().isNotEqualTo(userTenantId);
        assertThat(rows("select * from tenants where user_id = ?", admin.userId()))
                .isEqualTo(rows("select * from tenants where user_id = ?", user.userId()));
        assertThat(rows("select name, deleted_at from rooms where user_id = ? order by name", admin.userId()))
                .isEqualTo(rows("select name, deleted_at from rooms where user_id = ? order by name", user.userId()));
        String policies = "select p.* from tenant_billing_policies p join tenants t on t.tenant_id = p.tenant_id"
                + " where t.user_id = ? order by p.effective_from_month";
        assertThat(rows(policies, admin.userId())).isEqualTo(rows(policies, user.userId()));
        String payments = "select * from payments where user_id = ? order by billing_month";
        assertThat(rows(payments, admin.userId())).isNotEmpty().isEqualTo(rows(payments, user.userId()));
        String receipts = "select idempotency_key_hash, payload_hash, deleted_at"
                + " from contract_tenant_registration_receipts where user_id = ?";
        assertThat(rows(receipts, admin.userId())).isEqualTo(rows(receipts, user.userId()));
        String documents = "select analysis_status, decision_status, tenant_id is not null as linked, draft_revision,"
                + " warning_count, stored_document_status, rejection_reason"
                + " from contract_documents where user_id = ?";
        assertThat(rows(documents, admin.userId())).isEqualTo(rows(documents, user.userId()));
        String jobs = "select status, completed_at is not null as completed, result_notified_at is not null as notified"
                + " from contract_uploads where user_id = ?";
        assertThat(rows(jobs, admin.userId())).isEqualTo(rows(jobs, user.userId()));
        String notifications = "select * from notifications where user_id = ?";
        assertThat(rows(notifications, admin.userId())).isEqualTo(rows(notifications, user.userId()));
        ContractDocumentSnapshot read = contractJobService
                .getJob(admin.userId(), admin.jobId())
                .documents()
                .getFirst();
        assertThat(read.decisionStatus()).isEqualTo(ExternalContractDecisionStatus.REGISTERED);
    }

    @Test
    void selectedOwnedPropertyAndItsUpdateAreCommittedWithTheTenantAndReadByTheUser() {
        Submitted submitted = submitForReview();
        Long target = properties
                .save(Property.create(submitted.userId(), "기존 이름", "기존 주소"))
                .getPropertyId();
        AdminContractPropertySelection selection =
                new AdminContractPropertySelection(target, new AdminContractPropertyValues("수정 이름", null), null);
        AdminContractRegistrationResult result = adminContractTenantRegistration.register(
                submitted.userId(),
                UUID.fromString(submitted.jobId()),
                submitted.documentId(),
                "selected-building",
                adminPayload(),
                selection);

        assertThat(result.propertyId()).isEqualTo(target);
        assertThat(tenants.findById(result.tenantId()).orElseThrow().getPropertyId())
                .isEqualTo(target);
        Property read = properties.findById(target).orElseThrow();
        assertThat(read.getName()).isEqualTo("수정 이름");
        assertThat(read.getAddress()).isNull();
        assertThat(jdbc.queryForObject(
                        "select property_id from rooms where user_id = ?", Long.class, submitted.userId()))
                .isEqualTo(target);
        assertThat(jdbc.queryForObject(
                        "select property_id from contract_documents where document_public_id = ?",
                        Long.class,
                        submitted.documentId()))
                .isEqualTo(submitted.propertyId());
        assertThat(rows("select * from tenant_billing_policies where tenant_id = ?", result.tenantId()))
                .isNotEmpty();
        // 영수증 재생은 나중에 바꾼 건물 정보를 다시 덮어쓰지 않는다.
        jdbc.update("update properties set name = '후속 수정' where property_id = ?", target);
        assertThat(adminContractTenantRegistration.register(
                        submitted.userId(),
                        UUID.fromString(submitted.jobId()),
                        submitted.documentId(),
                        "selected-building",
                        adminPayload(),
                        selection))
                .isEqualTo(result);
        assertThat(properties.findById(target).orElseThrow().getName()).isEqualTo("후속 수정");
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void newPropertyIsCreatedOnlyOnceAndItsTenantIsVisibleThroughTheUserMapping(boolean allowContractOverlap) {
        Submitted submitted = submitForReview();
        ContractOcrRegistrationPayload payload =
                new ContractOcrRegistrationPayload(adminValues(), true, allowContractOverlap);
        AdminContractPropertySelection selection =
                new AdminContractPropertySelection(null, null, new AdminContractPropertyValues("검수 새 건물", "서울 주소"));
        AdminContractRegistrationResult result = adminContractTenantRegistration.register(
                submitted.userId(),
                UUID.fromString(submitted.jobId()),
                submitted.documentId(),
                "new-building",
                payload,
                selection);
        assertThat(result.propertyId()).isPositive().isNotEqualTo(submitted.propertyId());
        Property property = properties.findById(result.propertyId()).orElseThrow();
        assertThat(property.getUserId()).isEqualTo(submitted.userId());
        assertThat(property.getName()).isEqualTo("검수 새 건물");
        assertThat(property.getAddress()).isEqualTo("서울 주소");
        assertThat(tenants.findById(result.tenantId()).orElseThrow().getPropertyId())
                .isEqualTo(property.getPropertyId());
        assertThat(adminContractTenantRegistration.register(
                        submitted.userId(),
                        UUID.fromString(submitted.jobId()),
                        submitted.documentId(),
                        "new-building",
                        payload,
                        selection))
                .isEqualTo(result);
        assertThat(count("properties", submitted.userId())).isEqualTo(2);
        AdminContractPropertySelection changed =
                new AdminContractPropertySelection(null, null, new AdminContractPropertyValues("다른 새 건물", "서울 주소"));
        assertThatThrownBy(() -> adminContractTenantRegistration.register(
                        submitted.userId(),
                        UUID.fromString(submitted.jobId()),
                        submitted.documentId(),
                        "new-building",
                        payload,
                        changed))
                .isInstanceOf(ContractOcrException.class)
                .extracting("errorCode")
                .isEqualTo(ContractOcrErrorCode.CONTRACT_OCR_IDEMPOTENCY_CONFLICT);
        assertThat(count("properties", submitted.userId())).isEqualTo(2);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void failedTenantRegistrationRollsBackNewPropertyAndLeavesTheDocumentPending(boolean allowContractOverlap) {
        Submitted submitted = submitForReview();
        ContractOcrDraftValues invalid = new ContractOcrDraftValues(
                "실패 임차인",
                "101",
                "잘못된 연락처",
                500000L,
                0L,
                1000000L,
                10,
                com.landy.contractocr.domain.type.ContractOcrBillingTiming.PREPAID,
                com.landy.contractocr.domain.type.ContractOcrBillingCycle.MONTHLY,
                START,
                null,
                com.landy.contractocr.domain.type.ContractOcrContractType.ROOM,
                false,
                null);
        AdminContractPropertySelection selection =
                new AdminContractPropertySelection(null, null, new AdminContractPropertyValues("롤백될 건물", null));
        assertThatThrownBy(() -> adminContractTenantRegistration.register(
                        submitted.userId(),
                        UUID.fromString(submitted.jobId()),
                        submitted.documentId(),
                        "failed-new-building",
                        new ContractOcrRegistrationPayload(invalid, true, allowContractOverlap),
                        selection))
                .isInstanceOf(AdminException.class)
                .extracting("errorCode")
                .isEqualTo(AdminErrorCode.INVALID_REQUEST);
        assertThat(count("properties", submitted.userId())).isOne();
        assertThat(count("tenants", submitted.userId())).isZero();
        assertThat(count("contract_tenant_registration_receipts", submitted.userId()))
                .isZero();
        assertThat(jdbc.queryForObject(
                        "select decision_status from contract_documents where document_public_id = ?",
                        String.class,
                        submitted.documentId()))
                .isEqualTo("PENDING");
    }

    @Test
    void overlappingTenantRollsBackPropertyUpdateAndForeignOrDeletedPropertiesAreRejected() {
        Submitted occupied = submitForReview();
        adminContractTenantRegistration.register(
                occupied.userId(),
                UUID.fromString(occupied.jobId()),
                occupied.documentId(),
                "occupied",
                adminPayload());
        Submitted duplicate = submitForReview(occupied.userId(), occupied.propertyId());
        AdminContractPropertySelection update =
                new AdminContractPropertySelection(null, new AdminContractPropertyValues("롤백 이름", "롤백 주소"), null);
        assertThatThrownBy(() -> adminContractTenantRegistration.register(
                        duplicate.userId(),
                        UUID.fromString(duplicate.jobId()),
                        duplicate.documentId(),
                        "overlap",
                        adminPayload(),
                        update))
                .isInstanceOf(AdminException.class)
                .extracting("errorCode")
                .isEqualTo(AdminErrorCode.TENANT_ROOM_NUMBER_DUPLICATED);
        assertThat(properties.findById(occupied.propertyId()).orElseThrow().getName())
                .isEqualTo("등록 대조 건물");
        Submitted foreign = submitForReview();
        AdminContractPropertySelection foreignSelection = new AdminContractPropertySelection(
                foreign.propertyId(), new AdminContractPropertyValues("타인 변경", null), null);
        assertThatThrownBy(() -> adminContractTenantRegistration.register(
                        duplicate.userId(),
                        UUID.fromString(duplicate.jobId()),
                        duplicate.documentId(),
                        "foreign",
                        adminPayload(),
                        foreignSelection))
                .isInstanceOf(AdminException.class)
                .extracting("errorCode")
                .isEqualTo(AdminErrorCode.PROPERTY_FORBIDDEN);
        assertThat(properties.findById(foreign.propertyId()).orElseThrow().getName())
                .isEqualTo("등록 대조 건물");
        jdbc.update("update properties set deleted_at = current_timestamp where property_id = ?", foreign.propertyId());
        assertThatThrownBy(() -> adminContractTenantRegistration.register(
                        duplicate.userId(),
                        UUID.fromString(duplicate.jobId()),
                        duplicate.documentId(),
                        "deleted",
                        adminPayload(),
                        foreignSelection))
                .isInstanceOf(AdminException.class)
                .extracting("errorCode")
                .isEqualTo(AdminErrorCode.PROPERTY_NOT_FOUND);
        assertThat(count("tenants", occupied.userId())).isOne();
    }

    @Test
    void registrationReceiptsReplayAcrossBothPaths() throws Exception {
        Submitted userRegistered = submitForReview();
        Long tenantId = contractTenantRegistrationManager
                .register(
                        userRegistered.userId(),
                        userRegistered.jobId(),
                        userRegistered.documentId().toString(),
                        "manual-auto-shared",
                        userCommand())
                .tenantId();
        UUID userJobId = UUID.fromString(userRegistered.jobId());

        assertThat(adminContractTenantRegistration
                        .register(
                                userRegistered.userId(),
                                userJobId,
                                userRegistered.documentId(),
                                "manual-auto-shared",
                                adminPayload())
                        .tenantId())
                .isEqualTo(tenantId);
        ContractOcrRegistrationPayload changed = new ContractOcrRegistrationPayload(adminValues(), false);
        assertThatThrownBy(() -> adminContractTenantRegistration.register(
                        userRegistered.userId(), userJobId, userRegistered.documentId(), "manual-auto-shared", changed))
                .isInstanceOf(ContractOcrException.class)
                .extracting("errorCode")
                .isEqualTo(ContractOcrErrorCode.CONTRACT_OCR_IDEMPOTENCY_CONFLICT);
        assertThatThrownBy(() -> adminContractTenantRegistration.register(
                        userRegistered.userId(), userJobId, userRegistered.documentId(), "other-key", adminPayload()))
                .isInstanceOf(ContractOcrException.class)
                .extracting("errorCode")
                .isEqualTo(ContractOcrErrorCode.CONTRACT_OCR_REGISTRATION_NOT_ALLOWED);

        Submitted adminRegistered = submitForReview();
        Long adminTenantId = adminContractTenantRegistration
                .register(
                        adminRegistered.userId(),
                        UUID.fromString(adminRegistered.jobId()),
                        adminRegistered.documentId(),
                        "manual-auto-shared",
                        adminPayload())
                .tenantId();
        assertThat(contractTenantRegistrationManager
                        .register(
                                adminRegistered.userId(),
                                adminRegistered.jobId(),
                                adminRegistered.documentId().toString(),
                                "manual-auto-shared",
                                userCommand())
                        .tenantId())
                .isEqualTo(adminTenantId);
        assertThatThrownBy(() -> contractTenantRegistrationManager.register(
                        adminRegistered.userId(),
                        adminRegistered.jobId(),
                        adminRegistered.documentId().toString(),
                        "manual-auto-shared",
                        new ContractTenantRegistrationCommand(userValues(), false)))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.CONTRACT_OCR_IDEMPOTENCY_CONFLICT);
        assertThat(count("tenants", adminRegistered.userId())).isOne();
        assertThat(count("tenants", userRegistered.userId())).isOne();
    }

    @Test
    void legacyAutoRegistrationRegistersThroughTheAdministratorAndTheUserReadsIt() throws Exception {
        Submitted submitted = submitForReview();
        UUID attemptId = UUID.randomUUID();
        ContractOcrArtifactReference draft = new ContractOcrArtifactReference("legacy/draft.json", "v1", "sha");
        when(contractOcrDraftArtifactReader.read(draft))
                .thenReturn(new ContractOcrDraftArtifact(adminValues(), List.of()));

        enqueueAutoRegistration(submitted, attemptId, draft);
        awaitActionStatus(attemptId, "SUCCEEDED");

        ContractDocumentSnapshot read = contractJobService
                .getJob(submitted.userId(), submitted.jobId())
                .documents()
                .getFirst();
        assertThat(read.decisionStatus()).isEqualTo(ExternalContractDecisionStatus.REGISTERED);
        assertThat(read.reviewState()).isNull();
        Map<String, Object> receipt = jdbc.queryForMap(
                "select idempotency_key_hash, payload_hash, tenant_id from contract_tenant_registration_receipts"
                        + " where document_public_id = ?",
                submitted.documentId());
        assertThat(receipt)
                .containsEntry(
                        "idempotency_key_hash", contractRequestHasher.hashIdempotencyKey("manual-auto-" + attemptId))
                .containsEntry("payload_hash", contractRequestHasher.hashPayload(userCommand()));
        assertThat(count("tenants", submitted.userId())).isOne();
        assertThat(jdbc.queryForObject(
                        "select type from notifications where user_id = ?", String.class, submitted.userId()))
                .isEqualTo("CONTRACT_REGISTERED");
        verify(slackContractOcrLegacyOpsNotifier, never()).notifyAutoRegisterFallback(anyString(), anyString());
    }

    @Test
    void legacyAutoRegistrationRejectionAlertsWithTheCodeNameAndLeavesTheDocumentForReview() throws Exception {
        Submitted registered = submitForReview();
        adminContractTenantRegistration.register(
                registered.userId(),
                UUID.fromString(registered.jobId()),
                registered.documentId(),
                "manual-register-first",
                adminPayload());
        // 같은 임대인·건물의 같은 호실·기간으로 두 번째 계약을 자동 등록하면 기간 중복으로 거절된다.
        Submitted duplicate = submitForReview(registered.userId(), registered.propertyId());
        UUID attemptId = UUID.randomUUID();
        ContractOcrArtifactReference draft = new ContractOcrArtifactReference("legacy/dup.json", "v1", "sha");
        when(contractOcrDraftArtifactReader.read(draft))
                .thenReturn(new ContractOcrDraftArtifact(adminValues(), List.of()));

        enqueueAutoRegistration(duplicate, attemptId, draft);
        awaitActionStatus(attemptId, "SUCCEEDED");

        verify(slackContractOcrLegacyOpsNotifier)
                .notifyAutoRegisterFallback(duplicate.documentId().toString(), "TENANT_ROOM_NUMBER_DUPLICATED");
        ContractDocumentSnapshot read = contractJobService
                .getJob(duplicate.userId(), duplicate.jobId())
                .documents()
                .getFirst();
        assertThat(read.decisionStatus()).isEqualTo(ExternalContractDecisionStatus.PENDING);
        assertThat(count("tenants", registered.userId())).isOne();
    }

    @Test
    void administratorRetryMatchesTheUserRetryAndItsReceiptReplaysForTheUser() throws Exception {
        Submitted user = submitForReview();
        Submitted admin = submitForReview();
        UUID attemptId = UUID.randomUUID();
        failRetryably(user, attemptId);
        failRetryably(admin, attemptId);

        contractDocumentRetryWriter.request(
                user.userId(), user.jobId(), user.documentId().toString(), "admin-retry-" + attemptId);
        adminContractRetryRequester.requestReviewRetry(99L, admin.documentId());

        String documents = "select analysis_status, analysis_stage, decision_status, current_attempt_public_id,"
                + " current_attempt_status, error_type, error_retryable, retry_available_at, rejection_reason"
                + " from contract_documents where user_id = ?";
        assertThat(rows(documents, admin.userId())).isEqualTo(rows(documents, user.userId()));
        String jobs = "select status, committed_at is not null as committed, completed_at is not null as completed,"
                + " result_notified_at from contract_uploads where user_id = ?";
        assertThat(rows(jobs, admin.userId())).isEqualTo(rows(jobs, user.userId()));
        String receipts = "select scope, idempotency_key_hash, deleted_at"
                + " from contract_idempotency_receipts where user_id = ? and scope = 'DOCUMENT_RETRY'";
        assertThat(rows(receipts, admin.userId())).isEqualTo(rows(receipts, user.userId()));
        // 사용자 경로가 관리자 영수증을 같은 키·payload로 재생한다. 해시가 다르면 멱등 충돌이 난다.
        contractDocumentRetryWriter.request(
                admin.userId(), admin.jobId(), admin.documentId().toString(), "admin-retry-" + attemptId);
        assertThat(jdbc.queryForObject(
                        "select count(*) from contract_idempotency_receipts"
                                + " where user_id = ? and scope = 'DOCUMENT_RETRY'",
                        Integer.class,
                        admin.userId()))
                .isOne();
        // 관리자 재시도는 커밋 뒤 검수 요청을 contract-ocr 알림으로 보낸다. 사용자 경로 알림은 제출 때 한 번뿐이다.
        verify(slackContractOcrReviewNotifier, timeout(5_000))
                .notifySubmitted(admin.documentId().toString(), 1);
        verify(slackContractOcrReviewNotifier, after(500).never())
                .notifySubmitted(eq(user.documentId().toString()), anyInt());
        verify(coreSlackContractReviewNotifier, after(500).times(1))
                .notifySubmitted(eq(admin.documentId().toString()), anyInt());
    }

    private void enqueueAutoRegistration(Submitted submitted, UUID attemptId, ContractOcrArtifactReference draft) {
        // 실제 이전 worker 승격 완료처럼 문서에 현재 attempt가 남아 있다.
        jdbc.update(
                "update contract_documents set current_attempt_public_id = ?, current_attempt_status = 'SUCCEEDED'"
                        + " where document_public_id = ?",
                attemptId,
                submitted.documentId());
        transactionTemplate.executeWithoutResult(status -> contractOcrLegacyActionAppender.enqueueAutoRegistration(
                UUID.fromString(submitted.jobId()), submitted.documentId(), attemptId, draft));
        contractOcrRecoveryService.recoverLegacyPending(100);
    }

    /** 배포 전 worker 실행이 재시도 가능하게 실패해 남긴 문서 상태를 만든다. 재시도 가능 시각은 UTC 벽시계로 지났다. */
    private void failRetryably(Submitted submitted, UUID attemptId) {
        jdbc.update(
                """
                update contract_documents
                set analysis_status = 'RETRYABLE_FAILED', analysis_stage = 'ANALYSIS',
                    current_attempt_public_id = ?, current_attempt_status = 'FAILED',
                    error_type = 'WORKER_TIMEOUT', error_retryable = true, retry_available_at = ?
                where document_public_id = ?
                """,
                attemptId,
                LocalDateTime.ofInstant(Instant.now().minusSeconds(60), ZoneOffset.UTC),
                submitted.documentId());
    }

    /** 다른 회수 신호와 함께 돌 수 있으므로 후속 작업이 기대 상태가 될 때까지 기다린다. */
    private void awaitActionStatus(UUID attemptId, String expected) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        String status = null;
        while (System.nanoTime() < deadline) {
            status = jdbc.queryForObject(
                    "select status from contract_ocr_action_outbox where attempt_public_id = ?",
                    String.class,
                    attemptId);
            if (expected.equals(status)) {
                return;
            }
            contractOcrRecoveryService.recoverLegacyPending(100);
            Thread.sleep(50);
        }
        assertThat(status).isEqualTo(expected);
    }

    private List<Map<String, Object>> rows(String sql, Long userId) {
        return jdbc.queryForList(sql, userId).stream()
                .map(row -> {
                    Map<String, Object> comparable = new LinkedHashMap<>(row);
                    comparable.keySet().removeAll(GENERATED);
                    return comparable;
                })
                .toList();
    }

    private int count(String table, Long userId) {
        return jdbc.queryForObject("select count(*) from " + table + " where user_id = ?", Integer.class, userId);
    }

    private String valuesJson() {
        return """
                {"name":"대조 임차인","roomNumber":"101","phone":"010-1234-5678",
                 "rentPrice":500000,"maintenanceFee":50000,"depositAmount":10000000,"paymentDay":10,
                 "billingTiming":"PREPAID","rentBillingCycle":"MONTHLY","startDate":"%s",
                 "endDate":"%s","contractType":"ROOM","parkingEnabled":false}
                """.formatted(START, START.plusYears(1).minusDays(1));
    }

    private ContractDraftValues userValues() {
        return objectMapper.readValue(valuesJson(), ContractDraftValues.class);
    }

    private ContractOcrDraftValues adminValues() {
        return objectMapper.readValue(valuesJson(), ContractOcrDraftValues.class);
    }

    private ContractTenantRegistrationCommand userCommand() {
        return new ContractTenantRegistrationCommand(userValues(), true);
    }

    private ContractOcrRegistrationPayload adminPayload() {
        return new ContractOcrRegistrationPayload(adminValues(), true);
    }

    private Submitted submitForReview() {
        Long userId = createUser().getUserId();
        Long propertyId = properties
                .save(Property.builder().userId(userId).name("등록 대조 건물").build())
                .getPropertyId();
        return submitForReview(userId, propertyId);
    }

    private Submitted submitForReview(Long userId, Long propertyId) {
        CreateContractSourceCommand source =
                new CreateContractSourceCommand(0, "image/jpeg", 100, "A".repeat(43) + "=");
        CreateContractJobCommand command =
                new CreateContractJobCommand(propertyId, List.of(new CreateContractDocumentCommand(List.of(source))));
        ContractJobSnapshot job = contractJobService
                .createPutJob(userId, "registration-" + UUID.randomUUID(), command)
                .job();
        String sourceId = job.documents().getFirst().sources().getFirst().sourceId();
        // 같은 임대인이 다시 제출해도 제출 영수증이 겹치지 않도록 제출마다 다른 키를 쓴다.
        ContractJobSnapshot submitted = contractJobService.submit(
                userId,
                job.jobId(),
                "commit-" + UUID.randomUUID(),
                new CommitContractJobCommand(List.of(new CommitContractSourceCommand(sourceId, "v1"))));
        return new Submitted(
                userId,
                propertyId,
                submitted.jobId(),
                UUID.fromString(submitted.documents().getFirst().documentId()));
    }

    @Autowired
    private AdminUsageSettlement adminUsageSettlement;

    @Autowired
    private com.landy.core.usage.infra.persistence.UsageAllowanceRepository usageAllowances;

    @Autowired
    private com.landy.core.usage.infra.persistence.UsageReservationRepository usageReservations;

    @Test
    void adminConsumesReservedContractWithoutCreatingLateMonthlyCredit() {
        Long userId = createUser().getUserId();
        String resourceKey = UUID.randomUUID().toString();
        transactionTemplate.executeWithoutResult(status -> {
            com.landy.core.usage.domain.entity.UsageAllowance allowance =
                    com.landy.core.usage.domain.entity.UsageAllowance.initial(userId);
            for (int i = 0; i < 5; i++) {
                assertThat(allowance.reserve(com.landy.core.usage.domain.type.UsageFeature.CONTRACT_REGISTRATION))
                        .isTrue();
                String key = i == 0 ? resourceKey : UUID.randomUUID().toString();
                usageReservations.save(com.landy.core.usage.domain.entity.UsageReservation.reserve(
                        userId, com.landy.core.usage.domain.type.UsageFeature.CONTRACT_REGISTRATION, key, false));
            }
            usageAllowances.saveAndFlush(allowance);
        });
        transactionTemplate.executeWithoutResult(status -> {
            adminUsageSettlement.settle(
                    userId, com.landy.admin.domain.type.AdminUsageFeature.CONTRACT_REGISTRATION, resourceKey, true);
            adminUsageSettlement.settle(
                    userId, com.landy.admin.domain.type.AdminUsageFeature.CONTRACT_REGISTRATION, resourceKey, false);
        });
        com.landy.core.usage.domain.entity.UsageAllowance observed =
                usageAllowances.findByUserId(userId).orElseThrow();
        assertThat(observed.getContractRemaining()).isZero();
        assertThat(observed.getContractReserved()).isEqualTo(4);
        assertThat(usageReservations
                        .findByFeatureAndResourceKey(
                                com.landy.core.usage.domain.type.UsageFeature.CONTRACT_REGISTRATION, resourceKey)
                        .orElseThrow()
                        .getStatus())
                .isEqualTo(com.landy.core.usage.domain.type.UsageReservationStatus.CONSUMED);
    }

    @Test
    void adminReturnsSameCoreAlimtalkReservationOnceAndPreservesUnlimitedBalance() {
        Long userId = createUser().getUserId();
        String messageKey = Long.toString(userId);
        String unlimitedKey = UUID.randomUUID().toString();
        transactionTemplate.executeWithoutResult(status -> {
            com.landy.core.usage.domain.entity.UsageAllowance allowance =
                    com.landy.core.usage.domain.entity.UsageAllowance.initial(userId);
            org.springframework.test.util.ReflectionTestUtils.setField(allowance, "alimtalkFreeLimit", 30);
            org.springframework.test.util.ReflectionTestUtils.setField(allowance, "alimtalkRemaining", 30);
            assertThat(allowance.reserve(com.landy.core.usage.domain.type.UsageFeature.ALIMTALK))
                    .isTrue();
            usageAllowances.saveAndFlush(allowance);
            usageReservations.save(com.landy.core.usage.domain.entity.UsageReservation.reserve(
                    userId, com.landy.core.usage.domain.type.UsageFeature.ALIMTALK, messageKey, false));
            usageReservations.save(com.landy.core.usage.domain.entity.UsageReservation.reserve(
                    userId, com.landy.core.usage.domain.type.UsageFeature.CONTRACT_REGISTRATION, unlimitedKey, true));
        });
        transactionTemplate.executeWithoutResult(status -> {
            adminUsageSettlement.settle(
                    userId, com.landy.admin.domain.type.AdminUsageFeature.ALIMTALK, messageKey, false);
            adminUsageSettlement.settle(
                    userId, com.landy.admin.domain.type.AdminUsageFeature.ALIMTALK, messageKey, false);
            adminUsageSettlement.settle(
                    userId, com.landy.admin.domain.type.AdminUsageFeature.CONTRACT_REGISTRATION, unlimitedKey, true);
            adminUsageSettlement.settle(
                    userId,
                    com.landy.admin.domain.type.AdminUsageFeature.CONTRACT_REGISTRATION,
                    "legacy-without-reservation",
                    true);
        });
        com.landy.core.usage.domain.entity.UsageAllowance observed =
                usageAllowances.findByUserId(userId).orElseThrow();
        assertThat(observed.getAlimtalkRemaining()).isEqualTo(30);
        assertThat(observed.getAlimtalkReserved()).isZero();
        assertThat(observed.getContractRemaining()).isEqualTo(5);
        assertThat(observed.getContractReserved()).isZero();
        assertThat(usageReservations
                        .findByFeatureAndResourceKey(com.landy.core.usage.domain.type.UsageFeature.ALIMTALK, messageKey)
                        .orElseThrow()
                        .getStatus())
                .isEqualTo(com.landy.core.usage.domain.type.UsageReservationStatus.RELEASED);
    }

    private User createUser() {
        User user = User.builder()
                .email(UUID.randomUUID() + "@example.com")
                .provider(OAuthProvider.GOOGLE)
                .userStatus(UserStatus.VERIFIED)
                .build();
        return users.saveAndFlush(user);
    }

    private record Submitted(Long userId, Long propertyId, String jobId, UUID documentId) {}
}

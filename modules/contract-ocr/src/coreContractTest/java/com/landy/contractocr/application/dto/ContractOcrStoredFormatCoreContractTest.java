package com.landy.contractocr.application.dto;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.lang.reflect.Constructor;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import com.landy.contractocr.domain.entity.ContractOcrArtifactReference;
import com.landy.contractocr.domain.type.ContractOcrBillingCycle;
import com.landy.contractocr.domain.type.ContractOcrBillingTiming;
import com.landy.contractocr.domain.type.ContractOcrContractType;
import com.landy.contractocr.domain.type.ContractOcrDraftField;
import com.landy.contractocr.domain.type.ContractOcrWarningCode;
import com.landy.contractocr.implementation.ContractOcrRequestHasher;
import com.landy.core.rental.contract.application.dto.ContractArtifactPromotionTask;
import com.landy.core.rental.contract.application.dto.ContractDraftArtifact;
import com.landy.core.rental.contract.application.dto.ContractPrefixPurgeTask;
import com.landy.core.rental.contract.domain.entity.ContractArtifactReference;
import com.landy.core.rental.contract.implementation.ContractDocumentRetryWriter;
import com.landy.core.rental.contract.implementation.ContractRequestHasher;
import com.landy.usecases.rental.contract.application.dto.ContractDraftField;
import com.landy.usecases.rental.contract.application.dto.ContractDraftValues;
import com.landy.usecases.rental.contract.application.dto.ContractTenantRegistrationCommand;
import com.landy.usecases.rental.contract.application.dto.ContractWarning;
import com.landy.usecases.rental.contract.application.dto.ContractWarningCode;
import com.landy.usecases.rental.contract.application.type.ExternalContractJobStatus;
import com.landy.usecases.rental.tenant.application.type.ExternalBillingCycle;
import com.landy.usecases.rental.tenant.application.type.ExternalBillingTiming;
import com.landy.usecases.rental.tenant.application.type.ExternalContractType;

/**
 * contract-ocr가 쓰는 저장·해시 형식이 사용자 경로(core)와 바이트까지 같은지, 그리고 지금의 바이트가 고정값과 같은지 대조한다.
 *
 * <p>storage outbox payload는 두 모듈이 서로의 행을 처리하고, draft JSON은 사용자 앱과 배포된 Lambda가 함께 읽고 쓰며, 등록·재시도
 * 영수증은 같은 JSON의 SHA-256으로 재생을 판정한다. 직렬화는 운영과 같은 Boot ObjectMapper(공통 실행 설정의
 * {@code spring.jackson.*})로 한다. 고정값이 바뀌면 이미 저장된 행·객체·영수증과 더는 맞지 않으므로 의도한 형식 변경이 아니면
 * 실패해야 한다.
 */
@SpringBootTest(
        classes = ContractOcrStoredFormatCoreContractTest.JacksonOnly.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE)
class ContractOcrStoredFormatCoreContractTest {

    private static final UUID DOCUMENT_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID JOB_ID = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final UUID ATTEMPT_ID = UUID.fromString("33333333-3333-3333-3333-333333333333");
    private static final String PREFIX = "temporary/users/7/jobs/" + JOB_ID + "/documents/" + DOCUMENT_ID + "/";
    private static final ContractOcrArtifactReference DRAFT = new ContractOcrArtifactReference(
            PREFIX + "review/revisions/2/abcd.json", "draft-v2", "ZHJhZnQtY2hlY2tzdW0=");
    private static final ContractOcrArtifactReference SOURCE = new ContractOcrArtifactReference(
            PREFIX + "sources/44444444-4444-4444-4444-444444444444/original", "source-v1", "c291cmNlLWNoZWNrc3Vt");

    // 앞의 11개 값은 null도 기록하고 계약 유형·주차 여부·차량번호는 null이면 뺀다.
    private static final String FULL_VALUES_JSON =
            "{\"name\":\"홍길동\",\"roomNumber\":\"101\",\"phone\":\"010-1234-5678\","
                    + "\"rentPrice\":500000,\"maintenanceFee\":50000,\"depositAmount\":10000000,\"paymentDay\":25,"
                    + "\"billingTiming\":\"PREPAID\",\"rentBillingCycle\":\"MONTHLY\",\"startDate\":\"2026-01-01\","
                    + "\"endDate\":\"2027-12-31\",\"contractType\":\"PARKING\",\"parkingEnabled\":true,"
                    + "\"vehicleNumber\":\"12가3456\"}";
    private static final String LEGACY_VALUES_JSON = "{\"name\":\"김철수\",\"roomNumber\":null,\"phone\":null,"
            + "\"rentPrice\":300000,\"maintenanceFee\":null,\"depositAmount\":null,\"paymentDay\":null,"
            + "\"billingTiming\":null,\"rentBillingCycle\":null,\"startDate\":null,\"endDate\":null}";

    @Autowired
    ObjectMapper objectMapper;

    @Test
    @DisplayName("draft 보존 payload는 사용자 경로와 같은 키 순서·값으로 쓰고 고정 바이트와 같다")
    void draftPromotionPayloadMatchesCore() {
        String contractOcr = json(new ContractOcrArtifactPromotionTask(DOCUMENT_ID, DRAFT, 0, List.of(SOURCE, DRAFT)));
        String core = json(
                new ContractArtifactPromotionTask(DOCUMENT_ID, core(DRAFT), 0, List.of(core(SOURCE), core(DRAFT))));

        assertThat(contractOcr)
                .isEqualTo(core)
                .isEqualTo("{\"documentId\":\"" + DOCUMENT_ID + "\",\"draft\":" + reference(DRAFT)
                        + ",\"warningCount\":0,\"completeAnalysis\":false,\"references\":[" + reference(SOURCE) + ","
                        + reference(DRAFT) + "]}");
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    @DisplayName("원본 보존 payload는 draft가 없거나 null이어도 읽고 사용자 경로와 같은 바이트로 다시 쓴다")
    void sourcePromotionPayloadWrittenByCoreIsReadable(boolean explicitNullDraft) {
        String core = json(new ContractArtifactPromotionTask(DOCUMENT_ID, null, 0, List.of(core(SOURCE))));
        String payload = explicitNullDraft ? core.replace("\"warningCount\"", "\"draft\":null,\"warningCount\"") : core;

        ContractOcrArtifactPromotionTask task = objectMapper.readValue(payload, ContractOcrArtifactPromotionTask.class);

        assertThat(task).isEqualTo(new ContractOcrArtifactPromotionTask(DOCUMENT_ID, null, 0, List.of(SOURCE)));
        assertThat(json(task)).isEqualTo(core);
        assertThat(objectMapper.readValue(
                        json(new ContractOcrArtifactPromotionTask(DOCUMENT_ID, DRAFT, 0, List.of(DRAFT))),
                        ContractArtifactPromotionTask.class))
                .isEqualTo(new ContractArtifactPromotionTask(DOCUMENT_ID, core(DRAFT), 0, List.of(core(DRAFT))));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "\"warningCount\":null,"})
    @DisplayName("원본 보존 payload의 warningCount 누락·null은 두 모듈 모두 거부한다")
    void missingOrNullWarningCountIsRejectedByBothModules(String warningCount) {
        String payload = "{\"documentId\":\"" + DOCUMENT_ID + "\"," + warningCount
                + "\"completeAnalysis\":false,\"references\":[" + reference(SOURCE) + "]}";

        assertThatThrownBy(() -> objectMapper.readValue(payload, ContractOcrArtifactPromotionTask.class))
                .isInstanceOf(JacksonException.class)
                .hasMessageContaining("warningCount");
        assertThatThrownBy(() -> objectMapper.readValue(payload, ContractArtifactPromotionTask.class))
                .isInstanceOf(JacksonException.class)
                .hasMessageContaining("warningCount");
    }

    @Test
    @DisplayName("문서 경로 삭제 payload는 사용자 경로와 같고 서로 읽힌다")
    void purgePayloadMatchesCore() {
        String contractOcr = json(new ContractOcrPrefixPurgeTask(DOCUMENT_ID, PREFIX));

        assertThat(contractOcr)
                .isEqualTo(json(new ContractPrefixPurgeTask(DOCUMENT_ID, PREFIX)))
                .isEqualTo("{\"documentId\":\"" + DOCUMENT_ID + "\",\"prefix\":\"" + PREFIX + "\"}");
        assertThat(objectMapper.readValue(contractOcr, ContractPrefixPurgeTask.class))
                .isEqualTo(new ContractPrefixPurgeTask(DOCUMENT_ID, PREFIX));
    }

    // 이전 worker 실행의 보존·자동 등록 payload는 contract-ocr만 읽지만 배포 전 버전이 이미 저장한 행과 같아야 한다.
    @Test
    @DisplayName("이전 worker 실행의 보존·자동 등록 payload는 배포 전 행과 같은 고정 바이트다")
    void legacyPayloadsKeepTheStoredFormat() {
        assertThat(json(new ContractOcrLegacyPromotionTask(DOCUMENT_ID, ATTEMPT_ID, DRAFT, 3, true, List.of(DRAFT))))
                .isEqualTo("{\"documentId\":\"" + DOCUMENT_ID + "\",\"attemptId\":\"" + ATTEMPT_ID + "\",\"draft\":"
                        + reference(DRAFT) + ",\"warningCount\":3,\"completeAnalysis\":true,\"references\":["
                        + reference(DRAFT) + "]}");
        assertThat(json(new ContractOcrLegacyAutoRegistrationTask(DOCUMENT_ID, ATTEMPT_ID, DRAFT)))
                .isEqualTo("{\"documentId\":\"" + DOCUMENT_ID + "\",\"attemptId\":\"" + ATTEMPT_ID + "\",\"draft\":"
                        + reference(DRAFT) + "}");
    }

    @Test
    @DisplayName("draft JSON은 사용자 경로와 같은 바이트이고 서로 읽힌다")
    void draftArtifactMatchesCore() {
        ContractOcrDraftArtifact contractOcr = new ContractOcrDraftArtifact(
                fullValues(),
                List.of(new ContractOcrWarning(
                        ContractOcrDraftField.rentPrice, ContractOcrWarningCode.AMBIGUOUS_VALUE, "금액 확인")));
        ContractDraftArtifact core = new ContractDraftArtifact(
                coreFullValues(),
                List.of(new ContractWarning(
                        ContractDraftField.rentPrice, ContractWarningCode.AMBIGUOUS_VALUE, "금액 확인")));

        byte[] contractOcrBytes =
                objectMapper.writerFor(ContractOcrDraftArtifact.class).writeValueAsBytes(contractOcr);

        assertThat(contractOcrBytes)
                .isEqualTo(objectMapper.writerFor(ContractDraftArtifact.class).writeValueAsBytes(core));
        assertThat(new String(contractOcrBytes, java.nio.charset.StandardCharsets.UTF_8))
                .isEqualTo(
                        "{\"values\":" + FULL_VALUES_JSON
                                + ",\"warnings\":[{\"field\":\"rentPrice\",\"code\":\"AMBIGUOUS_VALUE\",\"message\":\"금액 확인\"}]}");
        assertThat(objectMapper.readValue(contractOcrBytes, ContractDraftArtifact.class))
                .isEqualTo(core);
        assertThat(objectMapper.readValue(
                        objectMapper.writerFor(ContractDraftArtifact.class).writeValueAsBytes(core),
                        ContractOcrDraftArtifact.class))
                .isEqualTo(contractOcr);
    }

    @Test
    @DisplayName("등록 영수증 payload는 사용자 경로의 등록 command와 같은 JSON·해시이고 고정 해시와 같다")
    void registrationPayloadHashMatchesCore() {
        ContractRequestHasher coreHasher = new ContractRequestHasher(objectMapper);
        ContractOcrRequestHasher contractOcrHasher = new ContractOcrRequestHasher(objectMapper);
        ContractOcrRegistrationPayload full = new ContractOcrRegistrationPayload(fullValues(), true);
        ContractOcrRegistrationPayload legacy = new ContractOcrRegistrationPayload(legacyValues(), true);

        assertThat(json(full))
                .isEqualTo(json(new ContractTenantRegistrationCommand(coreFullValues(), true)))
                .isEqualTo("{\"values\":" + FULL_VALUES_JSON + ",\"notifyEnabled\":true}");
        assertThat(json(legacy))
                .isEqualTo(json(new ContractTenantRegistrationCommand(coreLegacyValues(), true)))
                .isEqualTo("{\"values\":" + LEGACY_VALUES_JSON + ",\"notifyEnabled\":true}");
        assertThat(contractOcrHasher.hashPayload(full))
                .isEqualTo(coreHasher.hashPayload(new ContractTenantRegistrationCommand(coreFullValues(), true)))
                .isEqualTo("7fc30e0bd8f66a5a7257da56605f0904ec7c3b2ff7b2d6b3cde1327a514b5425");
        assertThat(contractOcrHasher.hashPayload(legacy))
                .isEqualTo(coreHasher.hashPayload(new ContractTenantRegistrationCommand(coreLegacyValues(), true)))
                .isEqualTo("e6e488af33dc8c4823dbcf4495aae5ecc04a73080342eba58ecca6e55ade4a66");
    }

    @Test
    @DisplayName("관리자 재시도 영수증 payload는 사용자 앱 재시도와 같은 JSON·해시다")
    void retryPayloadHashMatchesCore() throws ReflectiveOperationException {
        Class<?> coreType = Class.forName(ContractDocumentRetryWriter.class.getName() + "$RetryIdempotencyPayload");
        Constructor<?> constructor = coreType.getDeclaredConstructor(UUID.class, UUID.class);
        constructor.setAccessible(true);
        Object corePayload = constructor.newInstance(JOB_ID, DOCUMENT_ID);
        ContractOcrDocumentRetryPayload contractOcrPayload = new ContractOcrDocumentRetryPayload(JOB_ID, DOCUMENT_ID);

        assertThat(json(contractOcrPayload))
                .isEqualTo(json(corePayload))
                .isEqualTo("{\"jobId\":\"" + JOB_ID + "\",\"documentId\":\"" + DOCUMENT_ID + "\"}");
        assertThat(new ContractOcrRequestHasher(objectMapper).hashPayload(contractOcrPayload))
                .isEqualTo(new ContractRequestHasher(objectMapper).hashPayload(corePayload))
                .isEqualTo("d1063e46bae6bc5fda2e01679eba13a2f76d4138a3440eb127f94cbd83511d19");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "",
                "manual-auto-33333333-3333-3333-3333-333333333333",
                "admin-retry-33333333-3333-3333-3333-333333333333",
                "manual-register-11111111-1111-1111-1111-111111111111-7fc30e0bd8f66a5a7257da56605f0904ec7c3b2ff7b2d6b3cde1327a514b5425",
                "한글-키 with spaces"
            })
    @DisplayName("멱등 키 해시는 사용자 경로와 같다")
    void idempotencyKeyHashMatchesCore(String key) {
        assertThat(new ContractOcrRequestHasher(objectMapper).hashIdempotencyKey(key))
                .isEqualTo(new ContractRequestHasher(objectMapper).hashIdempotencyKey(key));
    }

    @Test
    @DisplayName("멱등 키가 없으면 빈 문자열을 해시하고 대표 키의 해시는 고정값과 같다")
    void idempotencyKeyHashKeepsGoldenValues() {
        ContractOcrRequestHasher hasher = new ContractOcrRequestHasher(objectMapper);

        assertThat(hasher.hashIdempotencyKey(null))
                .isEqualTo(new ContractRequestHasher(objectMapper).hashIdempotencyKey(null))
                .isEqualTo("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855");
        assertThat(hasher.hashIdempotencyKey("manual-auto-" + ATTEMPT_ID))
                .isEqualTo("a52cfa17682760850b86d6d648fb34c391c16f0cbb86d1f6bc7d9e4d9bbcfba8");
        assertThat(hasher.hashIdempotencyKey("admin-retry-" + ATTEMPT_ID))
                .isEqualTo("37d02eb820fa812c292bc6847f28d54f113f2042350cb4ecad845a6fdb318efd");
    }

    @Test
    @DisplayName("전역 non_null 설정이 운영과 같게 적용된 매퍼로 대조한다")
    void usesTheRuntimeMapperConfiguration() {
        // 클래스·속성 수준 포함 규칙이 없는 값은 null이면 빠진다. 이 설정이 없으면 위 고정값이 모두 의미를 잃는다.
        assertThat(json(new NullableProbe(null, ExternalContractJobStatus.COMPLETED)))
                .isEqualTo("{\"status\":\"COMPLETED\"}");
    }

    private String json(Object value) {
        return objectMapper.writeValueAsString(value);
    }

    private static String reference(ContractOcrArtifactReference reference) {
        return "{\"key\":\"" + reference.key() + "\",\"versionId\":\"" + reference.versionId()
                + "\",\"checksumSha256\":\"" + reference.checksumSha256() + "\"}";
    }

    private static ContractArtifactReference core(ContractOcrArtifactReference reference) {
        return new ContractArtifactReference(reference.key(), reference.versionId(), reference.checksumSha256());
    }

    private static ContractOcrDraftValues fullValues() {
        return new ContractOcrDraftValues(
                "홍길동",
                "101",
                "010-1234-5678",
                500_000L,
                50_000L,
                10_000_000L,
                25,
                ContractOcrBillingTiming.PREPAID,
                ContractOcrBillingCycle.MONTHLY,
                LocalDate.of(2026, 1, 1),
                LocalDate.of(2027, 12, 31),
                ContractOcrContractType.PARKING,
                true,
                "12가3456");
    }

    private static ContractDraftValues coreFullValues() {
        return new ContractDraftValues(
                "홍길동",
                "101",
                "010-1234-5678",
                500_000L,
                50_000L,
                10_000_000L,
                25,
                ExternalBillingTiming.PREPAID,
                ExternalBillingCycle.MONTHLY,
                LocalDate.of(2026, 1, 1),
                LocalDate.of(2027, 12, 31),
                ExternalContractType.PARKING,
                true,
                "12가3456");
    }

    private static ContractOcrDraftValues legacyValues() {
        return new ContractOcrDraftValues("김철수", null, null, 300_000L, null, null, null, null, null, null, null);
    }

    private static ContractDraftValues coreLegacyValues() {
        return new ContractDraftValues("김철수", null, null, 300_000L, null, null, null, null, null, null, null);
    }

    private record NullableProbe(String missing, ExternalContractJobStatus status) {}

    @SpringBootConfiguration
    @ImportAutoConfiguration(JacksonAutoConfiguration.class)
    static class JacksonOnly {}
}

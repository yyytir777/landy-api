package com.landy.core.rental.contract.infra.s3;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;

import java.nio.charset.StandardCharsets;

import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import software.amazon.awssdk.core.ResponseBytes;
import software.amazon.awssdk.core.sync.ResponseTransformer;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.ServerSideEncryption;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import com.landy.core.fixture.ContractS3PropertiesFixture;
import com.landy.core.rental.contract.application.dto.ContractDraftArtifact;
import com.landy.core.rental.contract.domain.entity.ContractArtifactReference;
import com.landy.usecases.rental.tenant.application.type.ExternalBillingCycle;
import com.landy.usecases.rental.tenant.application.type.ExternalBillingTiming;

@ExtendWith(MockitoExtension.class)
class ContractDraftArtifactReaderTest {

    private static final String BUCKET = "landy-contract-ocr-test";
    private static final String KMS_KEY_ID = "arn:aws:kms:ap-northeast-2:111122223333:key/contract-ocr";
    private static final String KEY = "stored/users/7/documents/draft-1.json";
    private static final String VERSION_ID = "version-1";
    private static final String CHECKSUM = "gGvOhbLLYCVFhGgYYGvOhbLLYCVFhGgYYGvOhbLLYCU=";
    private static final ValidatorFactory VALIDATOR_FACTORY = Validation.buildDefaultValidatorFactory();

    @Mock
    private S3Client s3Client;

    @Test
    @DisplayName("maintenanceFee와 billingTiming이 없는 이전 revision draft도 누락 상태로 읽는다")
    void readsDraftWithoutMaintenanceFee() {
        String legacyDraft = """
                {
                  "values": {
                    "name": "김랜디",
                    "roomNumber": "101",
                    "phone": "010-1234-5678",
                    "rentPrice": 1000000,
                    "depositAmount": 100000000,
                    "paymentDay": 1,
                    "startDate": "2026-08-01",
                    "endDate": "2028-07-31"
                  },
                  "warnings": []
                }
                """;

        ContractDraftArtifact artifact = read(legacyDraft);

        assertThat(artifact.values().maintenanceFee()).isNull();
        assertThat(artifact.values().billingTiming()).isNull();
        assertThat(artifact.values().resolvedBillingTiming()).isEqualTo(ExternalBillingTiming.PREPAID);
        assertThat(artifact.values().rentPrice()).isEqualTo(1_000_000L);
    }

    @Test
    @DisplayName("maintenanceFee를 담은 draft를 읽는다")
    void readsDraftWithMaintenanceFee() {
        String draft = """
                {
                  "values": {
                    "name": "김랜디",
                    "roomNumber": "101",
                    "phone": "010-1234-5678",
                    "rentPrice": 1000000,
                    "maintenanceFee": 100000,
                    "depositAmount": 100000000,
                    "paymentDay": 1,
                    "billingTiming": "POSTPAID",
                    "startDate": "2026-08-01",
                    "endDate": "2028-07-31"
                  },
                  "warnings": [
                    {
                      "field": "maintenanceFee",
                      "code": "AMBIGUOUS_VALUE",
                      "message": "계약서에 관리비가 서로 다르게 적혀 있어 10만원으로 입력했어요."
                    }
                  ]
                }
                """;

        ContractDraftArtifact artifact = read(draft);

        assertThat(artifact.values().maintenanceFee()).isEqualTo(100_000L);
        assertThat(artifact.values().billingTiming()).isEqualTo(ExternalBillingTiming.POSTPAID);
        assertThat(artifact.warnings()).hasSize(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"YEARLY", "ONE_TIME"})
    @DisplayName("고정 참조의 과거 연세와 새 일시납 artifact를 같은 canonical 값으로 읽고 다른 문자열은 보존한다")
    void readsHistoricalAndNewOneTimeArtifacts(String storedCycle) {
        String draft = """
                {
                  "values": {
                    "name": "YEARLY",
                    "roomNumber": "101",
                    "phone": "010-1234-5678",
                    "rentPrice": 8000000,
                    "maintenanceFee": 50000,
                    "depositAmount": 0,
                    "paymentDay": 5,
                    "billingTiming": "PREPAID",
                    "rentBillingCycle": "%s",
                    "startDate": "2026-03-20",
                    "endDate": "2026-11-19"
                  },
                  "warnings": []
                }
                """.formatted(storedCycle);

        ContractDraftArtifact artifact = read(draft);

        assertThat(artifact.values().rentBillingCycle()).isEqualTo(ExternalBillingCycle.ONE_TIME);
        assertThat(artifact.values().rentPrice()).isEqualTo(8_000_000L);
        assertThat(artifact.values().name()).isEqualTo("YEARLY");
    }

    @SuppressWarnings("unchecked")
    private ContractDraftArtifact read(String body) {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        GetObjectResponse response = GetObjectResponse.builder()
                .versionId(VERSION_ID)
                .checksumSHA256(CHECKSUM)
                .contentType("application/json")
                .contentLength((long) bytes.length)
                .serverSideEncryption(ServerSideEncryption.AWS_KMS)
                .ssekmsKeyId(KMS_KEY_ID)
                .build();
        given(s3Client.getObject(any(GetObjectRequest.class), any(ResponseTransformer.class)))
                .willReturn(ResponseBytes.fromByteArray(response, bytes));
        return reader().read(new ContractArtifactReference(KEY, VERSION_ID, CHECKSUM));
    }

    private ContractDraftArtifactReader reader() {
        ObjectMapper objectMapper = JsonMapper.builder().build();
        Validator validator = VALIDATOR_FACTORY.getValidator();
        return new ContractDraftArtifactReader(
                s3Client,
                ContractS3PropertiesFixture.of(BUCKET, KMS_KEY_ID),
                new ContractArtifactProperties(1_048_576L),
                validator,
                objectMapper);
    }
}

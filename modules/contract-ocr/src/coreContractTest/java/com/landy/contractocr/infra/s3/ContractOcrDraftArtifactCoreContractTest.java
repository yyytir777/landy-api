package com.landy.contractocr.infra.s3;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.io.InputStream;
import java.time.Duration;
import java.time.LocalDate;
import java.util.List;

import jakarta.validation.Validation;
import jakarta.validation.Validator;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;

import software.amazon.awssdk.core.ResponseBytes;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.core.sync.ResponseTransformer;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.PutObjectResponse;
import software.amazon.awssdk.services.s3.model.ServerSideEncryption;
import tools.jackson.databind.ObjectMapper;

import com.landy.contractocr.application.dto.ContractOcrDraftArtifact;
import com.landy.contractocr.application.dto.ContractOcrDraftValues;
import com.landy.contractocr.application.dto.ContractOcrPreparedDraftArtifact;
import com.landy.contractocr.application.dto.ContractOcrWarning;
import com.landy.contractocr.domain.entity.ContractOcrArtifactReference;
import com.landy.contractocr.domain.type.ContractOcrBillingCycle;
import com.landy.contractocr.domain.type.ContractOcrBillingTiming;
import com.landy.contractocr.domain.type.ContractOcrDraftField;
import com.landy.contractocr.domain.type.ContractOcrWarningCode;
import com.landy.core.rental.contract.application.ContractPreparedDraftArtifact;
import com.landy.core.rental.contract.application.dto.ContractDraftArtifact;
import com.landy.core.rental.contract.domain.entity.ContractArtifactReference;
import com.landy.core.rental.contract.implementation.ContractDocumentKeyFactory;
import com.landy.core.rental.contract.infra.s3.ContractArtifactProperties;
import com.landy.core.rental.contract.infra.s3.ContractDraftArtifactReader;
import com.landy.core.rental.contract.infra.s3.ContractDraftArtifactWriter;
import com.landy.core.rental.contract.infra.s3.ContractS3Properties;
import com.landy.usecases.rental.contract.application.dto.ContractDraftField;
import com.landy.usecases.rental.contract.application.dto.ContractDraftValues;
import com.landy.usecases.rental.contract.application.dto.ContractWarning;
import com.landy.usecases.rental.contract.application.dto.ContractWarningCode;
import com.landy.usecases.rental.tenant.application.type.ExternalBillingCycle;
import com.landy.usecases.rental.tenant.application.type.ExternalBillingTiming;

/**
 * 관리자가 확정해 contract-ocr가 쓴 검수 draft를 사용자 경로(core)가 그대로 읽고, 사용자·Lambda가 쓴 draft를 contract-ocr가
 * 같은 규칙으로 읽는지 대조한다.
 *
 * <p>draft 바이트는 checksum과 S3 key를 정하므로 같은 값이면 같은 요청(key·checksum·암호화·태그·조건부 쓰기)으로 저장돼야 한다.
 * 읽기는 두 쪽 모두 모르는 키·뒤따르는 토큰을 거부하는 엄격한 해석이라 한쪽만 바뀌어도 다른 쪽이 읽지 못한다.
 */
@SpringBootTest(
        classes = ContractOcrDraftArtifactCoreContractTest.JacksonOnly.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE)
class ContractOcrDraftArtifactCoreContractTest {

    private static final String BUCKET = "landy-contract-ocr-test";
    private static final String KMS_KEY = "alias/landy-contract-ocr-test";
    private static final String PREFIX = "temporary/users/7/jobs/22222222-2222-2222-2222-222222222222/documents/"
            + "11111111-1111-1111-1111-111111111111/";

    private final Validator validator =
            Validation.buildDefaultValidatorFactory().getValidator();

    @Autowired
    ObjectMapper objectMapper;

    @Test
    @DisplayName("같은 값의 검수 draft는 사용자 경로와 같은 바이트·checksum·key·저장 요청으로 쓴다")
    void writesTheSameObjectAsCore() throws IOException {
        S3Client contractOcrS3 = s3Accepting();
        S3Client coreS3 = s3Accepting();
        ContractOcrDraftArtifactWriter contractOcrWriter = new ContractOcrDraftArtifactWriter(
                clients(contractOcrS3),
                contractOcrProperties(),
                contractOcrArtifactProperties(),
                new ContractOcrKeyFactory(),
                validator,
                objectMapper);
        ContractDraftArtifactWriter coreWriter = new ContractDraftArtifactWriter(
                coreS3,
                coreProperties(),
                new ContractArtifactProperties(1_048_576),
                new ContractDocumentKeyFactory(),
                validator,
                objectMapper);

        ContractOcrPreparedDraftArtifact contractOcrPrepared = contractOcrWriter.prepare(contractOcrDraft());
        ContractPreparedDraftArtifact corePrepared = coreWriter.prepare(coreDraft());
        ContractOcrArtifactReference contractOcrReference = contractOcrWriter.write(PREFIX, 2, contractOcrPrepared);
        ContractArtifactReference coreReference = coreWriter.write(PREFIX, 2, corePrepared);

        assertThat(contractOcrPrepared.bytes()).isEqualTo(corePrepared.bytes());
        assertThat(contractOcrPrepared.checksumSha256()).isEqualTo(corePrepared.checksumSha256());
        assertThat(contractOcrPrepared.checksumHex()).isEqualTo(corePrepared.checksumHex());
        assertThat(contractOcrReference.key()).isEqualTo(coreReference.key());
        assertThat(contractOcrReference.versionId()).isEqualTo(coreReference.versionId());
        assertThat(contractOcrReference.checksumSha256()).isEqualTo(coreReference.checksumSha256());
        PutObjectCall contractOcrPut = capturePut(contractOcrS3);
        PutObjectCall corePut = capturePut(coreS3);
        assertThat(contractOcrPut.request()).isEqualTo(corePut.request());
        assertThat(contractOcrPut.body()).isEqualTo(corePut.body()).isEqualTo(corePrepared.bytes());
    }

    @Test
    @DisplayName("contract-ocr가 쓴 draft를 사용자 경로가 엄격하게 읽어 같은 값을 얻는다")
    void coreReadsTheDraftWrittenByContractOcr() {
        byte[] bytes = objectMapper.writerFor(ContractOcrDraftArtifact.class).writeValueAsBytes(contractOcrDraft());
        S3Client s3 = s3Returning(bytes);
        ContractDraftArtifactReader coreReader = new ContractDraftArtifactReader(
                s3, coreProperties(), new ContractArtifactProperties(1_048_576), validator, objectMapper);

        ContractDraftArtifact read = coreReader.read(new ContractArtifactReference("draft-key", "draft-v1", "c2hh"));

        assertThat(read).isEqualTo(coreDraft());
    }

    @Test
    @DisplayName("사용자 경로가 쓴 draft를 contract-ocr가 엄격하게 읽어 같은 값을 얻는다")
    void contractOcrReadsTheDraftWrittenByCore() {
        byte[] bytes = objectMapper.writerFor(ContractDraftArtifact.class).writeValueAsBytes(coreDraft());
        ContractOcrDraftArtifactReader contractOcrReader = new ContractOcrDraftArtifactReader(
                clients(s3Returning(bytes)),
                contractOcrProperties(),
                contractOcrArtifactProperties(),
                validator,
                objectMapper);

        ContractOcrDraftArtifact read =
                contractOcrReader.read(new ContractOcrArtifactReference("draft-key", "draft-v1", "c2hh"));

        assertThat(read).isEqualTo(contractOcrDraft());
    }

    /** 성공했으면 읽은 값의 JSON을, 실패했으면 예외의 단순 클래스 이름과 메시지(실패 유형)를 결과로 쓴다. */
    private String outcome(java.util.function.Supplier<Object> read) {
        try {
            return "ok:" + objectMapper.writeValueAsString(read.get());
        } catch (RuntimeException exception) {
            return exception.getClass().getSimpleName() + ":" + exception.getMessage();
        }
    }

    private static ContractOcrDraftArtifact contractOcrDraft() {
        return new ContractOcrDraftArtifact(
                new ContractOcrDraftValues(
                        "홍길동",
                        "101",
                        "010-1234-5678",
                        500_000L,
                        null,
                        10_000_000L,
                        25,
                        ContractOcrBillingTiming.POSTPAID,
                        ContractOcrBillingCycle.MONTHLY,
                        LocalDate.of(2026, 1, 1),
                        null),
                List.of(new ContractOcrWarning(
                        ContractOcrDraftField.endDate, ContractOcrWarningCode.MISSING_VALUE, "종료일 확인")));
    }

    private static ContractDraftArtifact coreDraft() {
        return new ContractDraftArtifact(
                new ContractDraftValues(
                        "홍길동",
                        "101",
                        "010-1234-5678",
                        500_000L,
                        null,
                        10_000_000L,
                        25,
                        ExternalBillingTiming.POSTPAID,
                        ExternalBillingCycle.MONTHLY,
                        LocalDate.of(2026, 1, 1),
                        null),
                List.of(new ContractWarning(ContractDraftField.endDate, ContractWarningCode.MISSING_VALUE, "종료일 확인")));
    }

    private static S3Client s3Accepting() {
        S3Client s3 = mock(S3Client.class);
        when(s3.putObject(any(PutObjectRequest.class), any(RequestBody.class))).thenAnswer(invocation -> {
            PutObjectRequest request = invocation.getArgument(0);
            return PutObjectResponse.builder()
                    .versionId("draft-v2")
                    .checksumSHA256(request.checksumSHA256())
                    .build();
        });
        return s3;
    }

    private static S3Client s3Returning(byte[] bytes) {
        S3Client s3 = mock(S3Client.class);
        GetObjectResponse response = GetObjectResponse.builder()
                .versionId("draft-v1")
                .checksumSHA256("c2hh")
                .contentType("application/json")
                .contentLength((long) bytes.length)
                .serverSideEncryption(ServerSideEncryption.AWS_KMS)
                .ssekmsKeyId(KMS_KEY)
                .build();
        when(s3.getObject(any(GetObjectRequest.class), any(ResponseTransformer.class)))
                .thenReturn(ResponseBytes.fromByteArray(response, bytes));
        return s3;
    }

    private static PutObjectCall capturePut(S3Client s3) throws IOException {
        ArgumentCaptor<PutObjectRequest> request = ArgumentCaptor.forClass(PutObjectRequest.class);
        ArgumentCaptor<RequestBody> body = ArgumentCaptor.forClass(RequestBody.class);
        verify(s3).putObject(request.capture(), body.capture());
        try (InputStream content = body.getValue().contentStreamProvider().newStream()) {
            return new PutObjectCall(request.getValue(), content.readAllBytes());
        }
    }

    private static ContractOcrAwsClients clients(S3Client s3) {
        ContractOcrAwsClients clients = mock(ContractOcrAwsClients.class);
        when(clients.s3()).thenReturn(s3);
        return clients;
    }

    private static ContractOcrS3Properties contractOcrProperties() {
        return new ContractOcrS3Properties(
                BUCKET,
                "ap-northeast-2",
                KMS_KEY,
                "",
                "retention=temporary",
                "retention=stored",
                Duration.ofSeconds(2),
                Duration.ofSeconds(3),
                Duration.ofSeconds(5),
                Duration.ofSeconds(4),
                Duration.ofSeconds(5));
    }

    private static ContractOcrArtifactProperties contractOcrArtifactProperties() {
        return new ContractOcrArtifactProperties(1_048_576, 5_242_880, 20_971_520);
    }

    private static ContractS3Properties coreProperties() {
        return new ContractS3Properties(
                BUCKET,
                "ap-northeast-2",
                KMS_KEY,
                "",
                Duration.ofMinutes(30),
                "retention=temporary",
                "retention=stored",
                Duration.ofSeconds(2),
                Duration.ofSeconds(3),
                Duration.ofSeconds(5),
                Duration.ofSeconds(4),
                Duration.ofSeconds(30),
                4,
                2,
                Duration.ofSeconds(5));
    }

    private record PutObjectCall(PutObjectRequest request, byte[] body) {

        @Override
        public boolean equals(Object other) {
            return other instanceof PutObjectCall call
                    && request.equals(call.request)
                    && java.util.Arrays.equals(body, call.body);
        }

        @Override
        public int hashCode() {
            return request.hashCode() * 31 + java.util.Arrays.hashCode(body);
        }
    }

    @SpringBootConfiguration
    @ImportAutoConfiguration(JacksonAutoConfiguration.class)
    static class JacksonOnly {}
}

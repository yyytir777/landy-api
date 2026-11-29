package com.landy.admin.implementation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;

import com.landy.admin.global.exception.AdminErrorCode;
import com.landy.admin.global.exception.AdminException;
import com.landy.contractocr.application.dto.ContractOcrRegistrationPayload;
import com.landy.contractocr.global.exception.ContractOcrErrorCode;
import com.landy.contractocr.global.exception.ContractOcrException;
import com.landy.contractocr.global.exception.ContractOcrRegistrationRejectedException;
import com.landy.contractocr.global.exception.ContractStorageUnavailableException;

/**
 * 이전 자동 등록 포트가 관리자 업무 오류만 오류 코드 이름을 사유로 한 등록 거절로 바꾸고, 계약서 업무 오류와 재시도할 실패는 그대로
 * 전달하는지 확인한다.
 */
class AdminContractLegacyAutoRegistrationAdapterTest {

    private static final UUID JOB_ID = UUID.randomUUID();
    private static final UUID DOCUMENT_ID = UUID.randomUUID();
    private static final ContractOcrRegistrationPayload PAYLOAD = new ContractOcrRegistrationPayload(null, true);

    private final AdminContractTenantRegistration registration = mock(AdminContractTenantRegistration.class);
    private final AdminContractLegacyAutoRegistrationAdapter adapter =
            new AdminContractLegacyAutoRegistrationAdapter(registration);

    @Test
    void adminBusinessErrorsBecomeRejectionsNamedByTheirCode() {
        AdminException duplicated = AdminException.of(AdminErrorCode.TENANT_ROOM_NUMBER_DUPLICATED);
        when(registration.register(7L, JOB_ID, DOCUMENT_ID, "key", PAYLOAD)).thenThrow(duplicated);

        assertThatThrownBy(() -> adapter.register(7L, JOB_ID, DOCUMENT_ID, "key", PAYLOAD))
                .isInstanceOfSatisfying(ContractOcrRegistrationRejectedException.class, rejected -> {
                    assertThat(rejected.getReason()).isEqualTo("TENANT_ROOM_NUMBER_DUPLICATED");
                    assertThat(rejected.getCause()).isSameAs(duplicated);
                });
    }

    @Test
    void contractBusinessErrorsAndRetryableFailuresPassThrough() {
        ContractOcrException conflict = ContractOcrException.of(ContractOcrErrorCode.CONTRACT_OCR_IDEMPOTENCY_CONFLICT);
        ContractStorageUnavailableException storage =
                new ContractStorageUnavailableException(Duration.ofSeconds(5), new IllegalStateException("offline"));
        DataIntegrityViolationException constraint = new DataIntegrityViolationException("duplicate receipt");
        when(registration.register(7L, JOB_ID, DOCUMENT_ID, "key", PAYLOAD))
                .thenThrow(conflict)
                .thenThrow(storage)
                .thenThrow(constraint);

        assertThatThrownBy(() -> adapter.register(7L, JOB_ID, DOCUMENT_ID, "key", PAYLOAD))
                .isSameAs(conflict);
        assertThatThrownBy(() -> adapter.register(7L, JOB_ID, DOCUMENT_ID, "key", PAYLOAD))
                .isSameAs(storage);
        assertThatThrownBy(() -> adapter.register(7L, JOB_ID, DOCUMENT_ID, "key", PAYLOAD))
                .isSameAs(constraint);
    }
}

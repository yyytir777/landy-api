package com.landy.admin.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InOrder;

import com.landy.admin.application.dto.AdminContractDocumentDecisionResponse;
import com.landy.admin.application.dto.AdminContractRegistrationResult;
import com.landy.admin.application.dto.AdminRegisterContractDocumentCommand;
import com.landy.admin.application.dto.AdminRejectContractDocumentCommand;
import com.landy.admin.global.exception.AdminErrorCode;
import com.landy.admin.global.exception.AdminException;
import com.landy.admin.implementation.AdminContractDecisionRecorder;
import com.landy.admin.implementation.AdminContractDocumentReader;
import com.landy.admin.implementation.AdminContractDraftReader;
import com.landy.admin.implementation.AdminContractManualRegistration;
import com.landy.admin.implementation.AdminContractRetryRequester;
import com.landy.admin.implementation.AdminContractSourceViewReader;
import com.landy.admin.implementation.AdminContractUploadStatusReader;
import com.landy.contractocr.application.dto.ContractOcrDraftValues;

class AdminContractDocumentServiceTest {

    private final AdminContractManualRegistration registration = mock(AdminContractManualRegistration.class);
    private final AdminContractDecisionRecorder decisionRecorder = mock(AdminContractDecisionRecorder.class);
    private final AdminContractUploadStatusReader uploads = mock(AdminContractUploadStatusReader.class);
    private final AdminContractDocumentService service = new AdminContractDocumentService(
            mock(AdminContractDocumentReader.class),
            mock(AdminContractSourceViewReader.class),
            registration,
            decisionRecorder,
            uploads,
            mock(AdminContractRetryRequester.class),
            mock(AdminContractDraftReader.class));

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void registrationReturnsTheNewTenantAndReadsStatusAfterTheDecision(boolean allowContractOverlap) {
        UUID documentId = UUID.randomUUID();
        ContractOcrDraftValues values = mock(ContractOcrDraftValues.class);
        AdminContractRegistrationResult registered = new AdminContractRegistrationResult(documentId, 77L);
        when(registration.complete(9L, documentId, values, null, allowContractOverlap))
                .thenReturn(registered);
        when(uploads.read(documentId)).thenReturn("COMPLETED");

        AdminContractDocumentDecisionResponse response = service.register(
                9L, documentId, new AdminRegisterContractDocumentCommand(values, allowContractOverlap));

        assertThat(response)
                .isEqualTo(new AdminContractDocumentDecisionResponse(documentId, "REGISTERED", 77L, "COMPLETED"));
        InOrder order = inOrder(registration, uploads);
        order.verify(registration).complete(9L, documentId, values, null, allowContractOverlap);
        order.verify(uploads).read(documentId);
        verifyNoInteractions(decisionRecorder);
    }

    @Test
    void registrationFailureDoesNotReadACompletedStatus() {
        UUID documentId = UUID.randomUUID();
        ContractOcrDraftValues values = mock(ContractOcrDraftValues.class);
        when(registration.complete(9L, documentId, values, null, false))
                .thenThrow(new IllegalStateException("storage unavailable"));

        assertThatThrownBy(() -> service.register(9L, documentId, new AdminRegisterContractDocumentCommand(values)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("storage unavailable");
        verifyNoInteractions(uploads, decisionRecorder);
    }

    // 반려는 worker claim 없이 사유를 포함한 관리자 결정 트랜잭션을 호출한 뒤 업로드 상태를 읽는다.
    @Test
    void rejectionRecordsTheReasonBeforeReadingUploadStatus() {
        UUID documentId = UUID.randomUUID();
        when(uploads.read(documentId)).thenReturn("SUBMITTED");

        AdminContractDocumentDecisionResponse response = service.reject(
                9L, documentId, new AdminRejectContractDocumentCommand("UNREADABLE", true, "서명 확인이 필요해요."));

        assertThat(response)
                .isEqualTo(new AdminContractDocumentDecisionResponse(documentId, "REJECTED", null, "SUBMITTED"));
        InOrder order = inOrder(decisionRecorder, uploads);
        order.verify(decisionRecorder).reject(documentId, "UNREADABLE", true, "서명 확인이 필요해요.");
        order.verify(uploads).read(documentId);
        verifyNoInteractions(registration);
    }

    // 빈 반려 사유는 결정을 저장하지 않고 공통 요청 오류로 끝낸다.
    @Test
    void blankRejectionReasonDoesNotRecordADecision() {
        UUID documentId = UUID.randomUUID();

        assertThatThrownBy(() -> service.reject(9L, documentId, new AdminRejectContractDocumentCommand(" ", false)))
                .isInstanceOf(AdminException.class)
                .extracting("errorCode")
                .isEqualTo(AdminErrorCode.INVALID_REQUEST);
        verifyNoInteractions(decisionRecorder, uploads);
    }
}

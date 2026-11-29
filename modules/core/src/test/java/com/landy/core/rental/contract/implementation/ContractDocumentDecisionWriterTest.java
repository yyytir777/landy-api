package com.landy.core.rental.contract.implementation;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;

import com.landy.core.rental.contract.domain.entity.ContractDocument;
import com.landy.core.usage.domain.type.UsageFeature;
import com.landy.core.usage.implementation.UsageAllowanceManager;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;

class ContractDocumentDecisionWriterTest {

    private final UsageAllowanceManager usage = mock(UsageAllowanceManager.class);
    private final ContractDocumentDecisionWriter writer = new ContractDocumentDecisionWriter(
            usage,
            mock(ContractStorageOutboxAppender.class),
            mock(ContractDocumentKeyFactory.class),
            mock(ApplicationEventPublisher.class));

    @Test
    void invalidDocumentTransitionIsAUserFacingConflict() {
        ContractDocument document = mock(ContractDocument.class);
        doThrow(new IllegalStateException("registered document")).when(document).markDiscarded();
        assertThatThrownBy(() -> writer.discard(document))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        exception -> org.assertj.core.api.Assertions.assertThat(exception.getErrorCode())
                                .isEqualTo(ErrorCode.CONTRACT_OCR_DOCUMENT_NOT_DISCARDABLE));
        verifyNoInteractions(usage);
    }

    @Test
    void missingUsageReservationRemainsAnIntegrityFailure() {
        ContractDocument document = mock(ContractDocument.class);
        UUID documentId = UUID.randomUUID();
        when(document.getUserId()).thenReturn(7L);
        when(document.getDocumentPublicId()).thenReturn(documentId);
        IllegalStateException inconsistency = new IllegalStateException("reserved allowance is missing");
        doThrow(inconsistency).when(usage).settle(7L, UsageFeature.CONTRACT_REGISTRATION, documentId.toString(), false);
        assertThatThrownBy(() -> writer.discard(document)).isSameAs(inconsistency);
    }
}

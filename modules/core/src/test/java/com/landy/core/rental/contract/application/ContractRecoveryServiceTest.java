package com.landy.core.rental.contract.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.util.Collections;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.landy.core.rental.contract.application.dto.ContractStorageMessage;
import com.landy.core.rental.contract.implementation.ContractIdempotencyExecutor;
import com.landy.core.rental.contract.implementation.ContractJobResultNotifier;
import com.landy.core.rental.contract.implementation.ContractRecoveryPolicy;
import com.landy.core.rental.contract.implementation.ContractStorageOutboxRecorder;
import com.landy.core.rental.contract.implementation.ContractStorageProcessor;

class ContractRecoveryServiceTest {

    private final ContractStorageOutboxRecorder storage = mock(ContractStorageOutboxRecorder.class);
    private final ContractStorageProcessor storageProcessor = mock(ContractStorageProcessor.class);
    private final ContractJobResultNotifier results = mock(ContractJobResultNotifier.class);
    private final ContractIdempotencyExecutor receipts = mock(ContractIdempotencyExecutor.class);
    private final ContractRecoveryService service =
            new ContractRecoveryService(new ContractRecoveryPolicy(), storage, storageProcessor, results, receipts);

    // 이전 worker attempt·자동 등록 회수는 contract-ocr의 ContractOcrLegacyRecoveryService가 검증한다.
    @Test
    @DisplayName("파일 작업 시도 수를 반환하고 결과 알림·영수증도 회수한다")
    void recoversPendingOperations() {
        ContractStorageMessage message = mock(ContractStorageMessage.class);
        given(storage.claim(100)).willReturn(List.of(message));
        assertThat(service.recoverPending(100)).isEqualTo(1);
        verify(storageProcessor).execute(message);
        verify(results).reconcileUnnotified(100);
        verify(receipts).deleteExpired(100);
    }

    @Test
    @DisplayName("시작 이벤트 하나가 작업을 무한히 점유하지 않도록 열 번으로 제한한다")
    void boundsRecoveryWork() {
        given(storage.claim(100)).willReturn(Collections.nCopies(100, mock(ContractStorageMessage.class)));
        assertThat(service.recoverPending(100)).isEqualTo(1000);
        verify(storage, times(10)).claim(100);
    }

    @Test
    void rejectsInvalidBatchSize() {
        assertThatThrownBy(() -> service.recoverPending(0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.recoverPending(101)).isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(storage, storageProcessor, results, receipts);
    }
}

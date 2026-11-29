package com.landy.contractocr.infra;

import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import com.landy.contractocr.application.ContractOcrAnalysisInvoker;
import com.landy.contractocr.application.ContractOcrAnalysisTask;
import com.landy.contractocr.domain.event.ContractOcrAnalysisRequestedEvent;
import com.landy.contractocr.implementation.ContractOcrAnalysisManager;

class ContractOcrAnalysisRequestedListenerTest {

    private final ContractOcrAnalysisManager contractOcrAnalysisManager = mock(ContractOcrAnalysisManager.class);
    private final ContractOcrAnalysisInvoker invoker = mock(ContractOcrAnalysisInvoker.class);

    @Test
    void 삭제되거나_만료된_분석은_유료호출을_제출하지_않는다() {
        UUID id = UUID.randomUUID();
        when(contractOcrAnalysisManager.dispatchTask(id)).thenReturn(Optional.empty());
        listener().invoke(new ContractOcrAnalysisRequestedEvent(id));
        verifyNoInteractions(invoker);
    }

    @Test
    void 제출실패는_분석에만_기록하고_자동으로_재시도하지_않는다() {
        UUID id = UUID.randomUUID();
        var task = new ContractOcrAnalysisTask(
                "1",
                id.toString(),
                UUID.randomUUID().toString(),
                UUID.randomUUID().toString(),
                1L,
                2L,
                List.of());
        when(contractOcrAnalysisManager.dispatchTask(id)).thenReturn(Optional.of(task));
        doThrow(new IllegalStateException("provider failure")).when(invoker).invoke(task);
        listener().invoke(new ContractOcrAnalysisRequestedEvent(id));
        verify(invoker).invoke(task);
        verify(contractOcrAnalysisManager).failDispatch(id);
    }

    @SuppressWarnings("unchecked")
    private ContractOcrAnalysisRequestedListener listener() {
        ObjectProvider<ContractOcrAnalysisInvoker> provider = mock(ObjectProvider.class);
        when(provider.getObject()).thenReturn(invoker);
        return new ContractOcrAnalysisRequestedListener(contractOcrAnalysisManager, provider);
    }
}

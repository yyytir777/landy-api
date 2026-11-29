package com.landy.admin.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.SimpleTransactionStatus;

import com.landy.admin.application.dto.AdminMaintenanceQuoteCorrectionListResponse;
import com.landy.admin.implementation.AdminMaintenanceCorrectionReader;
import com.landy.admin.implementation.AdminMaintenanceDetailReader;
import com.landy.admin.implementation.AdminMaintenanceListReader;
import com.landy.admin.implementation.AdminMaintenanceQuoteAccessValidator;
import com.landy.admin.infra.persistence.AdminMaintenanceQuoteCorrectionRepository;

/** 통합된 조회 facade도 검증 순서와 정정 이력의 읽기 격리를 유지한다. */
class AdminMaintenanceQueryServiceTest {

    private final AdminMaintenanceQuoteAccessValidator quoteReader = mock(AdminMaintenanceQuoteAccessValidator.class);
    private final AdminMaintenanceQuoteCorrectionRepository corrections =
            mock(AdminMaintenanceQuoteCorrectionRepository.class);
    private final AdminMaintenanceQueryService service = new AdminMaintenanceQueryService(
            mock(AdminMaintenanceDetailReader.class),
            mock(AdminMaintenanceListReader.class),
            quoteReader,
            new AdminMaintenanceCorrectionReader(corrections));

    @Test
    void correctionHistoryStillUsesReadOnlyRepeatableReadThroughTheMergedFacadeProxy() {
        PlatformTransactionManager transactionManager = mock(PlatformTransactionManager.class);
        when(transactionManager.getTransaction(org.mockito.ArgumentMatchers.any()))
                .thenReturn(new SimpleTransactionStatus());
        ProxyFactory proxyFactory = new ProxyFactory(service);
        proxyFactory.addAdvice(
                new TransactionInterceptor(transactionManager, new AnnotationTransactionAttributeSource()));
        AdminMaintenanceQueryService proxiedService = (AdminMaintenanceQueryService) proxyFactory.getProxy();

        // 범위를 벗어난 offset은 빈 응답이지만, 대상 열람 자격과 조회 TX는 동일하게 적용한다.
        AdminMaintenanceQuoteCorrectionListResponse response =
                proxiedService.listCorrections(9L, Integer.MAX_VALUE, 100);

        assertThat(response)
                .isEqualTo(new AdminMaintenanceQuoteCorrectionListResponse(List.of(), Integer.MAX_VALUE, 100, false));
        verify(quoteReader).requireVisible(9L);
        verifyNoInteractions(corrections);
        ArgumentCaptor<TransactionDefinition> transaction = ArgumentCaptor.forClass(TransactionDefinition.class);
        verify(transactionManager).getTransaction(transaction.capture());
        assertThat(transaction.getValue().isReadOnly()).isTrue();
        assertThat(transaction.getValue().getIsolationLevel())
                .isEqualTo(TransactionDefinition.ISOLATION_REPEATABLE_READ);
    }
}

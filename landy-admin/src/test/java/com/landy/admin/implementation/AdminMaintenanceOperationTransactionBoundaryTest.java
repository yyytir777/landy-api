package com.landy.admin.implementation;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionAttribute;

/** 관리자 진입점이 별도 Service 없이 호출하는 운영 기록 작업이 각자 쓰기 트랜잭션을 여는지 확인한다. */
class AdminMaintenanceOperationTransactionBoundaryTest {

    @Test
    void operatorWriteStepsOwnTheirWriteTransactionsWithoutAServiceFacade() {
        AnnotationTransactionAttributeSource transactionAttributes = new AnnotationTransactionAttributeSource();
        List<Class<?>> operatorWriteSteps = List.of(
                AdminMaintenanceQuoteRecorder.class,
                AdminMaintenanceQuoteCorrectionRecorder.class,
                AdminMaintenanceProcessingUpdater.class);
        List<String> checked = new ArrayList<>();
        for (Class<?> operatorWriteStep : operatorWriteSteps) {
            for (Method method : operatorWriteStep.getDeclaredMethods()) {
                if (!Modifier.isPublic(method.getModifiers())) continue;
                // 관리자 진입점이 별도 Service 없이 호출하므로 잠금·검증·저장이 각 작업의 쓰기 트랜잭션에 묶여야 한다.
                TransactionAttribute attribute =
                        transactionAttributes.getTransactionAttribute(method, operatorWriteStep);
                assertThat(attribute).as(method.toGenericString()).isNotNull();
                assertThat(attribute.isReadOnly()).as(method.toGenericString()).isFalse();
                assertThat(attribute.getPropagationBehavior())
                        .as(method.toGenericString())
                        .isEqualTo(TransactionDefinition.PROPAGATION_REQUIRED);
                checked.add(method.getName());
            }
        }
        assertThat(checked)
                .containsExactlyInAnyOrder(
                        "recordDelivery", "recordResponse", "correct", "changeRequest", "changeQuote");
    }
}

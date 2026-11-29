package com.landy.admin.presentation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Optional;

import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.beans.BeanUtils;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.landy.admin.application.dto.AdminMaintenancePhotoViewResponse;
import com.landy.admin.domain.entity.AdminMaintenancePhoto;
import com.landy.admin.domain.entity.AdminMaintenanceRequestOperation;
import com.landy.admin.domain.type.AdminMaintenancePhotoStatus;
import com.landy.admin.domain.type.AdminMaintenanceRequestStatus;
import com.landy.admin.global.exception.AdminErrorCode;
import com.landy.admin.global.exception.AdminException;
import com.landy.admin.implementation.AdminMaintenancePhotoReader;
import com.landy.admin.implementation.AdminMaintenancePhotoViewLinkIssuer;
import com.landy.admin.infra.persistence.AdminMaintenancePhotoRepository;
import com.landy.admin.infra.persistence.AdminMaintenanceRequestOperationRepository;
import com.landy.admin.infra.s3.AdminMaintenancePhotoViewUrlSigner;

/** 관리자 사진 조회가 초안·미완료 사진을 숨기고, 읽기 트랜잭션의 사진 확인 뒤 트랜잭션 밖에서 URL을 받는지 검사한다. */
class AdminMaintenancePhotoControllerTest {

    private final AdminMaintenanceRequestOperationRepository requests =
            mock(AdminMaintenanceRequestOperationRepository.class);
    private final AdminMaintenancePhotoRepository photos = mock(AdminMaintenancePhotoRepository.class);
    private final AdminMaintenancePhotoViewUrlSigner signer = mock(AdminMaintenancePhotoViewUrlSigner.class);
    private final AdminMaintenanceRequestOperation request =
            BeanUtils.instantiateClass(AdminMaintenanceRequestOperation.class);
    private final AdminMaintenancePhoto photo = BeanUtils.instantiateClass(AdminMaintenancePhoto.class);
    private AdminMaintenancePhotoController controller;

    @BeforeEach
    void setup() {
        ReflectionTestUtils.setField(request, "requestId", 2L);
        ReflectionTestUtils.setField(request, "status", AdminMaintenanceRequestStatus.SUBMITTED);
        ReflectionTestUtils.setField(photo, "photoId", 1L);
        ReflectionTestUtils.setField(photo, "requestId", 2L);
        ReflectionTestUtils.setField(photo, "storageKey", "maintenance/requests/2/photo");
        ReflectionTestUtils.setField(photo, "objectVersionId", "version-1");
        ReflectionTestUtils.setField(photo, "status", AdminMaintenancePhotoStatus.READY);
        when(requests.findByRequestIdAndDeletedAtIsNull(anyLong())).thenReturn(Optional.empty());
        when(requests.findByRequestIdAndDeletedAtIsNull(2L)).thenAnswer(invocation -> {
            assertThat(TransactionSynchronizationManager.isCurrentTransactionReadOnly())
                    .isTrue();
            return Optional.of(request);
        });
        when(photos.findById(anyLong())).thenReturn(Optional.empty());
        when(photos.findById(1L)).thenReturn(Optional.of(photo));
        when(signer.sign(any(), any())).thenAnswer(invocation -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                    .isFalse();
            return new AdminMaintenancePhotoViewResponse(
                    "https://private.example/view", Instant.parse("2026-09-17T00:05:00Z"));
        });
        ProxyFactory proxyFactory = new ProxyFactory(new AdminMaintenancePhotoReader(requests, photos));
        proxyFactory.setProxyTargetClass(true);
        proxyFactory.addAdvice(
                new TransactionInterceptor(new MemoryTransactionManager(), new AnnotationTransactionAttributeSource()));
        controller = new AdminMaintenancePhotoController(
                (AdminMaintenancePhotoReader) proxyFactory.getProxy(), new AdminMaintenancePhotoViewLinkIssuer(signer));
    }

    @Test
    void submittedReadyPhotoGetsPinnedVersionUrlOutsideTheLookupTransaction() {
        assertThat(controller.view(2L, 1L))
                .isEqualTo(new AdminMaintenancePhotoViewResponse(
                        "https://private.example/view", Instant.parse("2026-09-17T00:05:00Z")));
        verify(signer).sign("maintenance/requests/2/photo", "version-1");
    }

    @Test
    void draftOrDeletedRequestIsHiddenBeforeStorageAccess() {
        ReflectionTestUtils.setField(request, "status", AdminMaintenanceRequestStatus.DRAFT);
        assertErrorCode(() -> controller.view(2L, 1L), AdminErrorCode.MAINTENANCE_REQUEST_NOT_FOUND);
        // 삭제된 요청은 삭제 조건을 건 조회에서 찾지 못한다.
        assertErrorCode(() -> controller.view(3L, 1L), AdminErrorCode.MAINTENANCE_REQUEST_NOT_FOUND);
        verifyNoInteractions(signer);
    }

    @Test
    void missingForeignOrUnfinishedPhotoIsNotFound() {
        assertErrorCode(() -> controller.view(2L, 9L), AdminErrorCode.MAINTENANCE_PHOTO_NOT_FOUND);
        ReflectionTestUtils.setField(photo, "requestId", 3L);
        assertErrorCode(() -> controller.view(2L, 1L), AdminErrorCode.MAINTENANCE_PHOTO_NOT_FOUND);
        ReflectionTestUtils.setField(photo, "requestId", 2L);
        for (AdminMaintenancePhotoStatus status : AdminMaintenancePhotoStatus.values()) {
            if (status == AdminMaintenancePhotoStatus.READY) continue;
            ReflectionTestUtils.setField(photo, "status", status);
            assertErrorCode(() -> controller.view(2L, 1L), AdminErrorCode.MAINTENANCE_PHOTO_NOT_FOUND);
        }
        ReflectionTestUtils.setField(photo, "status", AdminMaintenancePhotoStatus.READY);
        photo.markDeleted(LocalDateTime.of(2026, 9, 17, 9, 0));
        assertErrorCode(() -> controller.view(2L, 1L), AdminErrorCode.MAINTENANCE_PHOTO_NOT_FOUND);
        verifyNoInteractions(signer);
    }

    @Test
    void storageFailureBecomesTheUnavailableError() {
        when(signer.sign(any(), any())).thenThrow(new IllegalStateException("Maintenance storage unavailable"));
        assertErrorCode(() -> controller.view(2L, 1L), AdminErrorCode.MAINTENANCE_STORAGE_UNAVAILABLE);
    }

    private void assertErrorCode(ThrowingCallable action, AdminErrorCode errorCode) {
        assertThatThrownBy(action)
                .isInstanceOfSatisfying(
                        AdminException.class, e -> assertThat(e.getErrorCode()).isEqualTo(errorCode));
    }

    private static final class MemoryTransactionManager extends AbstractPlatformTransactionManager {

        @Override
        protected Object doGetTransaction() {
            return new Object();
        }

        @Override
        protected void doBegin(Object transaction, TransactionDefinition definition) {}

        @Override
        protected void doCommit(DefaultTransactionStatus status) {}

        @Override
        protected void doRollback(DefaultTransactionStatus status) {}
    }
}

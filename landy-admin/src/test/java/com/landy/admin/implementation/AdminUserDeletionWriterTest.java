package com.landy.admin.implementation;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.landy.admin.domain.entity.AdminAppleCredential;
import com.landy.admin.domain.entity.AdminUserAccount;
import com.landy.admin.global.exception.AdminErrorCode;
import com.landy.admin.global.exception.AdminException;
import com.landy.admin.infra.persistence.AdminAppleCredentialRepository;
import com.landy.admin.infra.persistence.AdminUserAccountRepository;
import com.landy.contractocr.implementation.ContractOcrUserDataEraser;

/** 대행 탈퇴가 사용자 탈퇴와 같은 잠금·정리 순서를 지키고 실패 시 이후 단계를 실행하지 않는지 확인한다. */
@ExtendWith(MockitoExtension.class)
class AdminUserDeletionWriterTest {

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private static final Instant NOW = Instant.parse("2026-10-01T01:00:00Z");

    @Mock
    private AdminUserAccountRepository accounts;

    @Mock
    private AdminAppleCredentialRepository appleCredentials;

    @Mock
    private ContractOcrUserDataEraser contract;

    @Mock
    private AdminRentalUserDataEraser rental;

    @Mock
    private AdminNotificationUserDataEraser notification;

    @Mock
    private AdminAuthUserDataEraser auth;

    @Mock
    private AdminMaintenanceUserDataEraser maintenance;

    @Mock
    private AdminSmsUserDataEraser sms;

    @Mock
    private AdminSubscriptionUserDataEraser subscription;

    @Mock
    private AdminUsageSettlement usageSettlement;

    @Test
    void locksUserThenErasesContextsInUserDeletionOrderAndMarksAccountLast() {
        AdminUserAccount account = mock(AdminUserAccount.class);
        when(accounts.lockActive(7L)).thenReturn(Optional.of(account));
        when(notification.eraseForUser(7L)).thenReturn(List.of(31L, 32L));

        writer().delete(7L);

        InOrder order =
                inOrder(accounts, contract, rental, notification, auth, maintenance, sms, subscription, account);
        order.verify(accounts).lockActive(7L);
        order.verify(contract).eraseDocuments(7L);
        order.verify(rental).eraseForUser(7L);
        order.verify(notification).eraseForUser(7L);
        order.verify(auth).eraseForUser(7L);
        order.verify(maintenance).eraseForUser(7L);
        order.verify(sms).eraseForUser(7L);
        order.verify(subscription).eraseForUser(7L);
        order.verify(contract).eraseAnalyses(7L);
        // 사용자 탈퇴는 토큰을 엔티티 삭제로 지워 DELETE가 커밋 직전에 나간다. 같은 잠금 순서를 위해 마지막에 지운다.
        order.verify(notification).purgeDeviceTokens(List.of(31L, 32L));
        order.verify(account).markDeleted(LocalDateTime.ofInstant(NOW, SEOUL));
        order.verifyNoMoreInteractions();
        verifyNoInteractions(appleCredentials);
    }

    @Test
    void missingOrDeletedUserIsRejectedBeforeAnyErasure() {
        when(accounts.lockActive(7L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> writer().delete(7L))
                .isInstanceOf(AdminException.class)
                .extracting("errorCode")
                .isEqualTo(AdminErrorCode.USER_NOT_FOUND);
        verifyNoInteractions(contract, rental, notification, auth, maintenance, sms, subscription, usageSettlement);
    }

    @Test
    void appleUserCredentialIsSecuredBeforeTheUserLockAndRemovedAfterLocalErasure() {
        AdminUserAccount account = mock(AdminUserAccount.class);
        AdminAppleCredential credential = mock(AdminAppleCredential.class);
        when(appleCredentials.findByUserIdAndDeletedAtIsNull(7L)).thenReturn(Optional.of(credential));
        when(accounts.lockActive(7L)).thenReturn(Optional.of(account));
        when(notification.eraseForUser(7L)).thenReturn(List.of());

        writer().deleteAppleUser(7L);

        InOrder order = inOrder(appleCredentials, accounts, auth, account);
        order.verify(appleCredentials).findByUserIdAndDeletedAtIsNull(7L);
        order.verify(accounts).lockActive(7L);
        order.verify(auth).eraseForUser(7L);
        order.verify(account).markDeleted(LocalDateTime.ofInstant(NOW, SEOUL));
        order.verify(appleCredentials).delete(credential);
    }

    @Test
    void appleCredentialThatVanishedAfterRevocationAbortsAsRevocationFailure() {
        when(appleCredentials.findByUserIdAndDeletedAtIsNull(7L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> writer().deleteAppleUser(7L))
                .isInstanceOf(AdminException.class)
                .extracting("errorCode")
                .isEqualTo(AdminErrorCode.APPLE_TOKEN_REVOCATION_FAILED);
        verifyNoInteractions(
                accounts, contract, rental, notification, auth, maintenance, sms, subscription, usageSettlement);
    }

    @Test
    void failingContextStopsLaterStepsSoTheTransactionRollsBackAsAWhole() {
        AdminUserAccount account = mock(AdminUserAccount.class);
        when(accounts.lockActive(7L)).thenReturn(Optional.of(account));
        IllegalStateException failure = new IllegalStateException("rental failed");
        doThrow(failure).when(rental).eraseForUser(7L);

        assertThatThrownBy(() -> writer().delete(7L)).isSameAs(failure);
        verifyNoInteractions(notification, auth, maintenance, sms, subscription);
        verify(account, never()).markDeleted(any());
    }

    private AdminUserDeletionWriter writer() {
        return new AdminUserDeletionWriter(
                accounts,
                appleCredentials,
                contract,
                rental,
                notification,
                auth,
                maintenance,
                sms,
                subscription,
                usageSettlement,
                Clock.fixed(NOW, SEOUL));
    }
}

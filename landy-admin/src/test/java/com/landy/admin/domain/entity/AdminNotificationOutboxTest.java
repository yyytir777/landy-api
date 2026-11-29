package com.landy.admin.domain.entity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import com.landy.admin.domain.type.AdminNotificationDeliveryStatus;
import com.landy.admin.fixture.AdminNotificationOutboxFixture;
import com.landy.admin.global.exception.AdminErrorCode;
import com.landy.admin.global.exception.AdminException;

class AdminNotificationOutboxTest {

    @ParameterizedTest
    @EnumSource(
            value = AdminNotificationDeliveryStatus.class,
            names = {"FAILED", "SKIPPED"})
    void requeueResetsFinishedFailureToFreshPendingSoDispatchClaimsItAgain(AdminNotificationDeliveryStatus status) {
        AdminNotificationOutbox outbox = AdminNotificationOutboxFixture.attempted(status);

        outbox.requeue();

        assertThat(outbox.getStatus()).isEqualTo(AdminNotificationDeliveryStatus.PENDING);
        assertThat(outbox.getAttempts()).isZero();
        assertThat(outbox.getLastAttemptedAt()).isNull();
        assertThat(outbox.getLastErrorCode()).isNull();
        assertThat(outbox.getLastErrorMessage()).isNull();
    }

    @ParameterizedTest
    @EnumSource(
            value = AdminNotificationDeliveryStatus.class,
            names = {"PENDING", "SENDING", "SENT"})
    void requeueRejectsOutboxThatIsWaitingSendingOrSent(AdminNotificationDeliveryStatus status) {
        AdminNotificationOutbox outbox = AdminNotificationOutboxFixture.attempted(status);

        assertThatThrownBy(outbox::requeue)
                .isInstanceOf(AdminException.class)
                .extracting("errorCode")
                .isEqualTo(AdminErrorCode.OUTBOX_NOT_REQUEUEABLE);
        assertThat(outbox.getStatus()).isEqualTo(status);
        assertThat(outbox.getAttempts()).isEqualTo(2);
    }
}

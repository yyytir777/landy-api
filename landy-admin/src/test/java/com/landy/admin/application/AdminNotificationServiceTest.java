package com.landy.admin.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.verifyNoInteractions;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.landy.admin.application.dto.AdminDispatchNotificationsResponse;
import com.landy.admin.application.dto.AdminDispatchResult;
import com.landy.admin.application.dto.AdminDispatchSummary;
import com.landy.admin.application.dto.AdminSendNotificationCommand;
import com.landy.admin.implementation.AdminNotificationOutboxDispatcher;
import com.landy.admin.implementation.AdminNotificationReader;
import com.landy.admin.implementation.AdminNotificationWriter;
import com.landy.admin.implementation.AdminUserReader;

@ExtendWith(MockitoExtension.class)
class AdminNotificationServiceTest {

    @Mock
    private AdminNotificationReader notificationReader;

    @Mock
    private AdminUserReader userReader;

    @Mock
    private AdminNotificationOutboxDispatcher outboxDispatcher;

    @Mock
    private AdminNotificationWriter notificationWriter;

    @InjectMocks
    private AdminNotificationService service;

    @Test
    void failedCreationNeverStartsDispatch() {
        given(notificationWriter.appendWithOutboxes(1L, "title", "body"))
                .willThrow(new IllegalStateException("storage failed"));

        assertThatThrownBy(() -> service.sendCustom(new AdminSendNotificationCommand(1L, "title", "body")))
                .isInstanceOf(IllegalStateException.class);

        verifyNoInteractions(outboxDispatcher);
    }

    @Test
    void dispatchClampsRequestedSizeToMaximum() {
        given(outboxDispatcher.dispatchBatch(100))
                .willReturn(AdminDispatchSummary.of(100, new AdminDispatchResult(80, 12, 8, 0)));

        AdminDispatchNotificationsResponse response = service.dispatchNotifications(200);

        then(outboxDispatcher).should().dispatchBatch(100);
        assertThat(response).isEqualTo(new AdminDispatchNotificationsResponse(100, 80, 12, 8, 0));
    }
}

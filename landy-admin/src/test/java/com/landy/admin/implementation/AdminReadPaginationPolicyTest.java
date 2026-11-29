package com.landy.admin.implementation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;

import com.landy.admin.global.exception.AdminErrorCode;
import com.landy.admin.global.exception.AdminException;
import com.landy.admin.infra.persistence.AdminAppReleasePolicyRepository;
import com.landy.admin.infra.persistence.AdminNotificationOutboxQueryRepository;
import com.landy.admin.infra.persistence.AdminNotificationQueryRepository;

/** 작업 계층으로 옮긴 조회 정책이 페이지 위치·상한·서버 정렬을 보존한다. 임대 조회는 {@link AdminRentalReadPaginationPolicyTest}가 확인한다. */
class AdminReadPaginationPolicyTest {

    private static final Pageable REQUESTED_PAGE = PageRequest.of(3, 250);

    @Test
    void releasePolicyListPreservesSmallPageAndDefaultSort() {
        AdminAppReleasePolicyRepository policies = mock(AdminAppReleasePolicyRepository.class);
        AdminReleasePolicyReader reader = new AdminReleasePolicyReader(policies);

        reader.findActive(PageRequest.of(2, 15));

        ArgumentCaptor<Pageable> page = ArgumentCaptor.forClass(Pageable.class);
        verify(policies).findAllByDeletedAtIsNull(page.capture());
        assertThat(page.getValue())
                .isEqualTo(PageRequest.of(2, 15, Sort.by(Sort.Direction.DESC, "appReleasePolicyId")));
    }

    @Test
    void notificationsApplyRequestedDateDirectionAndIndependentStableIds() {
        var outboxes = mock(AdminNotificationOutboxQueryRepository.class);
        var notifications = mock(AdminNotificationQueryRepository.class);
        var reader = new AdminNotificationReader(outboxes, notifications);
        reader.findNotifications(7L, null, false, PageRequest.of(1, 7, Sort.by("createdAt")));
        reader.findOutboxes(7L, null, null, PageRequest.of(2, 9, Sort.by(Sort.Direction.DESC, "sentAt")));
        var notificationPage = ArgumentCaptor.forClass(Pageable.class);
        verify(notifications).findAllByAdminFilter(eq(7L), isNull(), eq(false), notificationPage.capture());
        assertThat(notificationPage.getValue()).isEqualTo(PageRequest.of(1, 7, Sort.by("createdAt", "notificationId")));
        var outboxPage = ArgumentCaptor.forClass(Pageable.class);
        verify(outboxes).findAllByAdminFilter(eq(7L), isNull(), isNull(), outboxPage.capture());
        assertThat(outboxPage.getValue())
                .isEqualTo(PageRequest.of(2, 9, Sort.by(Sort.Direction.DESC, "sentAt", "notificationOutboxEventId")));
    }

    @Test
    void unsupportedSortIsRejectedBeforeAnyNotificationQuery() {
        var outboxes = mock(AdminNotificationOutboxQueryRepository.class);
        var notifications = mock(AdminNotificationQueryRepository.class);
        var reader = new AdminNotificationReader(outboxes, notifications);
        assertThatThrownBy(() -> reader.findNotifications(
                        null, null, null, PageRequest.of(0, 20, Sort.by("title; DROP TABLE users"))))
                .isInstanceOf(AdminException.class)
                .extracting("errorCode")
                .isEqualTo(AdminErrorCode.QUERY_PARAM_INVALID);
        assertThatThrownBy(
                        () -> reader.findOutboxes(null, null, null, PageRequest.of(0, 20, Sort.by("notificationId"))))
                .isInstanceOf(AdminException.class)
                .extracting("errorCode")
                .isEqualTo(AdminErrorCode.QUERY_PARAM_INVALID);
        verifyNoInteractions(outboxes, notifications);
    }

    @Test
    void releasePolicyUpdateDateSortReachesTheFilteredRepository() {
        var policies = mock(AdminAppReleasePolicyRepository.class);
        var reader = new AdminReleasePolicyReader(policies);
        reader.findActive(null, null, PageRequest.of(1, 4, Sort.by("updatedAt")));
        var page = ArgumentCaptor.forClass(Pageable.class);
        verify(policies).findAllByAdminFilter(isNull(), isNull(), page.capture());
        assertThat(page.getValue()).isEqualTo(PageRequest.of(1, 4, Sort.by("updatedAt", "appReleasePolicyId")));
    }

    private void assertPage(Pageable page, String sortProperty) {
        assertThat(page).isEqualTo(PageRequest.of(3, 100, Sort.by(Sort.Direction.DESC, sortProperty)));
    }
}

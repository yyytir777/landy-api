package com.landy.admin.implementation;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.admin.application.dto.AdminAlimtalkListResponse;
import com.landy.admin.application.dto.AdminAlimtalkSummary;
import com.landy.admin.application.dto.AdminContractDocumentListResponse;
import com.landy.admin.application.dto.AdminContractDocumentResponse;
import com.landy.admin.application.dto.AdminNotificationListResponse;
import com.landy.admin.application.dto.AdminNotificationSummary;
import com.landy.admin.application.dto.AdminOutboxListResponse;
import com.landy.admin.application.dto.AdminOutboxSummary;
import com.landy.admin.domain.type.AdminAlimtalkRecipientType;
import com.landy.admin.infra.persistence.AdminOperationalIdentityQueryRepository;
import com.landy.admin.infra.persistence.AdminOperationalIdentityQueryRepository.Notification;
import com.landy.admin.infra.persistence.AdminOperationalIdentityQueryRepository.Property;
import com.landy.admin.infra.persistence.AdminOperationalIdentityQueryRepository.Tenant;
import com.landy.admin.infra.persistence.AdminOperationalIdentityQueryRepository.User;

/** ADMIN 운영 목록의 현재 연결 정보를 일괄 읽어 붙인다. 발송 당시 수신자 snapshot이 아니며 이력/count를 바꾸지 않는다. */
@Component
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class AdminOperationalDisplayReader {
    private final AdminOperationalIdentityQueryRepository identities;

    public AdminNotificationListResponse notifications(AdminNotificationListResponse source) {
        if (source.notifications().isEmpty()) return source;
        Map<Long, User> users = identities.users(ids(source.notifications(), AdminNotificationSummary::userId));
        Map<Long, Tenant> tenants = identities.tenants(ids(source.notifications(), AdminNotificationSummary::tenantId));
        List<AdminNotificationSummary> rows = source.notifications().stream()
                .map(row -> {
                    User user = lookup(users, row.userId());
                    Tenant tenant = lookup(tenants, row.tenantId());
                    return new AdminNotificationSummary(
                            row.notificationId(),
                            row.userId(),
                            row.tenantId(),
                            row.type(),
                            row.isRead(),
                            row.title(),
                            row.targetDate(),
                            row.createdAt(),
                            email(user),
                            phone(user),
                            name(tenant),
                            phone(tenant),
                            propertyName(tenant),
                            room(tenant),
                            row.content(),
                            row.sentAt());
                })
                .toList();
        return new AdminNotificationListResponse(rows, source.page(), source.size(), source.totalElements());
    }

    public AdminOutboxListResponse outboxes(AdminOutboxListResponse source) {
        if (source.outboxes().isEmpty()) return source;
        Map<Long, User> users = identities.users(ids(source.outboxes(), AdminOutboxSummary::userId));
        Map<Long, Notification> notifications =
                identities.notifications(ids(source.outboxes(), AdminOutboxSummary::notificationId));
        Set<Long> tenantIds = notifications.values().stream()
                .map(AdminOperationalIdentityQueryRepository.Notification::tenantId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        Map<Long, Tenant> tenants = identities.tenants(tenantIds);
        List<AdminOutboxSummary> rows = source.outboxes().stream()
                .map(row -> {
                    User user = lookup(users, row.userId());
                    Notification notification = lookup(notifications, row.notificationId());
                    Tenant tenant = notification == null ? null : lookup(tenants, notification.tenantId());
                    return new AdminOutboxSummary(
                            row.notificationOutboxEventId(),
                            row.userId(),
                            row.notificationId(),
                            row.fcmTokenId(),
                            row.tokenValue(),
                            row.status(),
                            row.attempts(),
                            row.lastAttemptedAt(),
                            row.sentAt(),
                            row.lastErrorCode(),
                            row.lastErrorMessage(),
                            row.createdAt(),
                            email(user),
                            phone(user),
                            name(tenant),
                            phone(tenant),
                            propertyName(tenant),
                            room(tenant),
                            notification == null ? null : notification.title(),
                            notification == null ? null : notification.tenantId(),
                            notification == null ? null : notification.targetDate());
                })
                .toList();
        return new AdminOutboxListResponse(rows, source.page(), source.size(), source.totalElements());
    }

    public AdminAlimtalkListResponse alimtalks(AdminAlimtalkListResponse source) {
        if (source.alimtalks().isEmpty()) return source;
        Set<Long> userIds = ids(source.alimtalks(), AdminAlimtalkSummary::userId);
        source.alimtalks().stream()
                .filter(row -> row.recipientType() == AdminAlimtalkRecipientType.USER)
                .map(AdminAlimtalkSummary::recipientId)
                .forEach(userIds::add);
        Map<Long, User> users = identities.users(userIds);
        Set<Long> tenantIds = source.alimtalks().stream()
                .filter(row -> row.recipientType() == AdminAlimtalkRecipientType.TENANT)
                .map(AdminAlimtalkSummary::recipientId)
                .collect(Collectors.toSet());
        Map<Long, Tenant> tenants = identities.tenants(tenantIds);
        List<AdminAlimtalkSummary> rows = source.alimtalks().stream()
                .map(row -> {
                    User user = lookup(users, row.userId());
                    Tenant tenant = row.recipientType() == AdminAlimtalkRecipientType.TENANT
                            ? lookup(tenants, row.recipientId())
                            : null;
                    User recipient = row.recipientType() == AdminAlimtalkRecipientType.USER
                            ? lookup(users, row.recipientId())
                            : null;
                    return new AdminAlimtalkSummary(
                            row.alimtalkId(),
                            row.userId(),
                            row.recipientType(),
                            row.recipientId(),
                            row.type(),
                            row.triggerSource(),
                            row.status(),
                            row.billingMonth(),
                            row.targetDate(),
                            row.amount(),
                            row.messageId(),
                            row.providerCode(),
                            row.requestedAt(),
                            row.updatedAt(),
                            email(user),
                            phone(user),
                            name(tenant),
                            phone(tenant),
                            propertyName(tenant),
                            room(tenant),
                            email(recipient),
                            tenant == null ? phone(recipient) : phone(tenant));
                })
                .toList();
        return new AdminAlimtalkListResponse(rows, source.page(), source.size(), source.totalElements());
    }

    public AdminContractDocumentListResponse documents(AdminContractDocumentListResponse source) {
        if (source.documents().isEmpty()) return source;
        Map<Long, User> users = identities.users(ids(source.documents(), AdminContractDocumentResponse::userId));
        Map<Long, Tenant> tenants =
                identities.tenants(ids(source.documents(), AdminContractDocumentResponse::tenantId));
        Map<Long, Property> properties =
                identities.properties(ids(source.documents(), AdminContractDocumentResponse::propertyId));
        List<AdminContractDocumentResponse> rows = source.documents().stream()
                .map(row -> {
                    User user = lookup(users, row.userId());
                    Tenant tenant = lookup(tenants, row.tenantId());
                    Property property = lookup(properties, row.propertyId());
                    return new AdminContractDocumentResponse(
                            row.documentId(),
                            row.uploadId(),
                            row.userId(),
                            row.propertyId(),
                            row.status(),
                            row.tenantId(),
                            row.createdAt(),
                            row.updatedAt(),
                            email(user),
                            phone(user),
                            name(tenant),
                            phone(tenant),
                            property == null ? null : property.name(),
                            room(tenant),
                            property == null ? null : property.address());
                })
                .toList();
        return new AdminContractDocumentListResponse(rows, source.page(), source.size(), source.totalElements());
    }

    private static <T> T lookup(Map<Long, T> values, Long id) {
        return id == null ? null : values.get(id);
    }

    private static <T> Set<Long> ids(Collection<T> rows, Function<T, Long> extract) {
        return rows.stream().map(extract).filter(Objects::nonNull).collect(Collectors.toSet());
    }

    private static String email(User user) {
        return user == null ? null : user.email();
    }

    private static String phone(User user) {
        return user == null ? null : user.phone();
    }

    private static String name(Tenant tenant) {
        return tenant == null ? null : tenant.name();
    }

    private static String phone(Tenant tenant) {
        return tenant == null ? null : tenant.phone();
    }

    private static String propertyName(Tenant tenant) {
        return tenant == null ? null : tenant.propertyName();
    }

    private static String room(Tenant tenant) {
        return tenant == null ? null : tenant.roomNumber();
    }
}

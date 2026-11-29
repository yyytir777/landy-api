package com.landy.admin.infra.persistence;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import javax.sql.DataSource;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import com.landy.admin.application.readmodel.AdminPaymentDuplicateIdentity;
import com.landy.admin.application.readmodel.AdminPaymentDuplicateKey;
import com.landy.admin.application.readmodel.AdminPaymentIdentity;

/** 납부마다 상세 API·엔티티를 추가로 읽지 않고 현재 페이지의 관계 표시정보만 한 번에 조회한다. */
@Repository
public class AdminPaymentIdentityQueryRepository {

    private final JdbcClient jdbcClient;

    public AdminPaymentIdentityQueryRepository(DataSource dataSource) {
        jdbcClient = JdbcClient.create(dataSource);
    }

    public Map<Long, AdminPaymentIdentity> findAll(Collection<Long> paymentIds) {
        if (paymentIds.isEmpty()) return Map.of();
        return jdbcClient
                .sql("""
                        SELECT pay.payment_id, t.property_id, p.name AS property_name, t.name AS tenant_name,
                               CASE WHEN r.room_id IS NOT NULL THEN coalesce(r.name, '주차') END AS room_number,
                               u.email AS user_email
                        FROM payments pay
                        LEFT JOIN tenants t ON t.tenant_id = pay.tenant_id AND t.deleted_at IS NULL
                        LEFT JOIN properties p ON p.property_id = t.property_id AND p.deleted_at IS NULL
                        LEFT JOIN rooms r ON r.room_id = t.room_id AND r.deleted_at IS NULL
                        LEFT JOIN users u ON u.user_id = pay.user_id AND u.deleted_at IS NULL
                        WHERE pay.payment_id IN (:paymentIds) AND pay.deleted_at IS NULL
                        """)
                .param("paymentIds", paymentIds)
                .query((rs, rowNumber) -> new AdminPaymentIdentity(
                        rs.getObject("payment_id", Long.class),
                        rs.getObject("property_id", Long.class),
                        rs.getString("property_name"),
                        rs.getString("tenant_name"),
                        rs.getString("room_number"),
                        rs.getString("user_email")))
                .list()
                .stream()
                .collect(Collectors.toUnmodifiableMap(AdminPaymentIdentity::paymentId, row -> row));
    }

    /** 현재 페이지의 그룹들만 한 번에 조회한다. 그룹별 납부 ID 조회나 관계별 추가 조회는 하지 않는다. */
    public Map<AdminPaymentDuplicateKey, AdminPaymentDuplicateIdentity> findDuplicateGroups(
            Collection<AdminPaymentDuplicateKey> keys) {
        if (keys.isEmpty()) return Map.of();
        List<String> predicates = new ArrayList<>();
        Map<String, Object> params = new HashMap<>();
        int index = 0;
        for (AdminPaymentDuplicateKey key : keys) {
            predicates.add("(pay.tenant_id = :tenant" + index + " AND pay.billing_month = :month" + index + ")");
            params.put("tenant" + index, key.tenantId());
            params.put("month" + index, key.billingMonth());
            index++;
        }
        List<DuplicatePaymentRow> rows = jdbcClient
                .sql("""
                        SELECT pay.payment_id, pay.tenant_id, pay.billing_month, t.name AS tenant_name,
                               CASE WHEN r.room_id IS NOT NULL THEN coalesce(r.name, '주차') END AS room_number,
                               p.property_id, p.name AS property_name, u.user_id, u.email AS user_email
                        FROM payments pay
                        LEFT JOIN tenants t ON t.tenant_id = pay.tenant_id AND t.deleted_at IS NULL
                        LEFT JOIN properties p ON p.property_id = t.property_id AND p.deleted_at IS NULL
                        LEFT JOIN rooms r ON r.room_id = t.room_id AND r.deleted_at IS NULL
                        LEFT JOIN users u ON u.user_id = t.user_id AND u.deleted_at IS NULL
                        WHERE pay.deleted_at IS NULL AND (
                        """ + String.join(" OR ", predicates) + ") ORDER BY pay.payment_id")
                .params(params)
                .query((rs, rowNumber) -> new DuplicatePaymentRow(
                        new AdminPaymentDuplicateKey(
                                rs.getObject("tenant_id", Long.class), rs.getObject("billing_month", LocalDate.class)),
                        rs.getObject("payment_id", Long.class),
                        rs.getString("tenant_name"),
                        rs.getString("room_number"),
                        rs.getObject("property_id", Long.class),
                        rs.getString("property_name"),
                        rs.getObject("user_id", Long.class),
                        rs.getString("user_email")))
                .list();
        return rows.stream().collect(Collectors.groupingBy(DuplicatePaymentRow::key)).entrySet().stream()
                .collect(Collectors.toUnmodifiableMap(Map.Entry::getKey, entry -> {
                    DuplicatePaymentRow first = entry.getValue().getFirst();
                    return new AdminPaymentDuplicateIdentity(
                            entry.getValue().stream()
                                    .map(DuplicatePaymentRow::paymentId)
                                    .toList(),
                            first.tenantName(),
                            first.roomNumber(),
                            first.propertyId(),
                            first.propertyName(),
                            first.userId(),
                            first.userEmail());
                }));
    }

    private record DuplicatePaymentRow(
            AdminPaymentDuplicateKey key,
            Long paymentId,
            String tenantName,
            String roomNumber,
            Long propertyId,
            String propertyName,
            Long userId,
            String userEmail) {}
}

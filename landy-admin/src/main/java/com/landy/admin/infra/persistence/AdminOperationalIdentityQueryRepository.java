package com.landy.admin.infra.persistence;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import javax.sql.DataSource;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** 운영 이력의 현재 연결 정보를 페이지 ID 집합으로 읽는다. 이력 행·count는 변경하지 않는다. */
@Repository
public class AdminOperationalIdentityQueryRepository {
    private final JdbcClient jdbc;

    public AdminOperationalIdentityQueryRepository(DataSource dataSource) {
        jdbc = JdbcClient.create(dataSource);
    }

    public Map<Long, User> users(Collection<Long> ids) {
        if (ids.isEmpty()) return Map.of();
        List<User> rows = jdbc.sql(
                        "SELECT user_id, email, phone FROM users WHERE user_id IN (:ids) AND deleted_at IS NULL")
                .param("ids", ids)
                .query((rs, row) -> new User(rs.getLong("user_id"), rs.getString("email"), rs.getString("phone")))
                .list();
        return rows.stream().collect(Collectors.toMap(User::id, Function.identity()));
    }

    public Map<Long, Tenant> tenants(Collection<Long> ids) {
        if (ids.isEmpty()) return Map.of();
        List<Tenant> rows = jdbc.sql("""
                SELECT t.tenant_id, t.name, t.phone, p.name AS property_name, p.address AS property_address,
                       CASE WHEN r.room_id IS NULL THEN NULL ELSE coalesce(r.name, '주차') END AS room_number
                FROM tenants t
                LEFT JOIN properties p ON p.property_id = t.property_id AND p.deleted_at IS NULL
                LEFT JOIN rooms r ON r.room_id = t.room_id AND r.deleted_at IS NULL
                WHERE t.tenant_id IN (:ids) AND t.deleted_at IS NULL
                """)
                .param("ids", ids)
                .query((rs, row) -> new Tenant(
                        rs.getLong("tenant_id"),
                        rs.getString("name"),
                        rs.getString("phone"),
                        rs.getString("property_name"),
                        rs.getString("property_address"),
                        rs.getString("room_number")))
                .list();
        return rows.stream().collect(Collectors.toMap(Tenant::id, Function.identity()));
    }

    public Map<Long, Property> properties(Collection<Long> ids) {
        if (ids.isEmpty()) return Map.of();
        List<Property> rows = jdbc.sql(
                        "SELECT property_id, name, address FROM properties WHERE property_id IN (:ids) AND deleted_at IS NULL")
                .param("ids", ids)
                .query((rs, row) ->
                        new Property(rs.getLong("property_id"), rs.getString("name"), rs.getString("address")))
                .list();
        return rows.stream().collect(Collectors.toMap(Property::id, Function.identity()));
    }

    public Map<Long, Notification> notifications(Collection<Long> ids) {
        if (ids.isEmpty()) return Map.of();
        List<Notification> rows = jdbc.sql(
                        "SELECT notification_id, tenant_id, title, target_date FROM notifications WHERE notification_id IN (:ids) AND deleted_at IS NULL")
                .param("ids", ids)
                .query((rs, row) -> new Notification(
                        rs.getLong("notification_id"),
                        rs.getObject("tenant_id", Long.class),
                        rs.getString("title"),
                        rs.getObject("target_date", LocalDate.class)))
                .list();
        return rows.stream().collect(Collectors.toMap(Notification::id, Function.identity()));
    }

    public record User(long id, String email, String phone) {}

    public record Tenant(
            long id, String name, String phone, String propertyName, String propertyAddress, String roomNumber) {}

    public record Property(long id, String name, String address) {}

    public record Notification(long id, Long tenantId, String title, LocalDate targetDate) {}
}

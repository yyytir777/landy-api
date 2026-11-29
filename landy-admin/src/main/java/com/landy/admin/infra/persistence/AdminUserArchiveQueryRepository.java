package com.landy.admin.infra.persistence;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import javax.sql.DataSource;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.support.PageableExecutionUtils;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import com.landy.admin.application.readmodel.AdminTenantSearchFilter;
import com.landy.admin.application.readmodel.AdminUserArchivePropertyRow;
import com.landy.admin.application.readmodel.AdminUserArchiveTenantRow;
import com.landy.admin.application.readmodel.AdminUserTenantRow;
import com.landy.admin.domain.type.AdminBillingTiming;
import com.landy.admin.domain.type.AdminContractType;
import com.landy.admin.domain.type.AdminRentChargeFrequency;
import com.landy.admin.implementation.AdminPageSort;
import com.landy.admin.implementation.AdminSearchTerms;

/** 현재 남아 있는 탈퇴 계정 소유 행을 active 목록과 별도 조건으로 읽는다. 삭제 시각의 일치 여부는 사용하지 않는다. */
@Repository
public class AdminUserArchiveQueryRepository {
    private static final Map<String, String> SORT_COLUMNS =
            Map.of("tenantId", "t.tenant_id", "createdAt", "t.created_at");
    private final JdbcClient jdbcClient;

    public AdminUserArchiveQueryRepository(DataSource dataSource) {
        this.jdbcClient = JdbcClient.create(dataSource);
    }

    public List<AdminUserArchivePropertyRow> properties(Long userId, LocalDateTime cutoff) {
        return jdbcClient
                .sql("""
                SELECT p.property_id, p.name, p.address, p.created_at, p.updated_at, p.deleted_at,
                       (SELECT count(*) FROM tenants t WHERE t.property_id=p.property_id
                          AND t.user_id=:userId AND t.created_at<=:cutoff) AS retained_tenant_count
                FROM properties p WHERE p.user_id=:userId AND p.created_at<=:cutoff
                ORDER BY p.name ASC, p.property_id ASC
                """)
                .param("userId", userId)
                .param("cutoff", cutoff)
                .query((rs, index) -> new AdminUserArchivePropertyRow(
                        rs.getObject("property_id", Long.class),
                        rs.getString("name"),
                        rs.getString("address"),
                        rs.getObject("created_at", LocalDateTime.class),
                        rs.getObject("updated_at", LocalDateTime.class),
                        rs.getObject("deleted_at", LocalDateTime.class),
                        rs.getLong("retained_tenant_count")))
                .list();
    }

    public Page<AdminUserArchiveTenantRow> tenants(
            Long userId, LocalDateTime cutoff, AdminTenantSearchFilter filter, LocalDate today, Pageable sortedPage) {
        Map<String, Object> params = new HashMap<>();
        params.put("userId", userId);
        params.put("cutoff", cutoff);
        StringBuilder where = new StringBuilder(" WHERE t.user_id=:userId AND t.created_at<=:cutoff");
        addEqual(where, params, "t.tenant_id", "tenantId", filter.tenantId());
        addEqual(where, params, "t.property_id", "propertyId", filter.propertyId());
        addEqual(
                where,
                params,
                "t.contract_type",
                "contractType",
                filter.contractType() == null ? null : filter.contractType().name());
        addEqual(where, params, "t.notify_enabled", "notifyEnabled", filter.notifyEnabled());
        addEqual(where, params, "t.start_date", "startDate", filter.startDate());
        addEqual(where, params, "t.end_date", "endDate", filter.endDate());
        if (filter.contractStatus() != null) {
            params.put("today", today);
            where.append(
                    switch (filter.contractStatus()) {
                        case UPCOMING -> " AND t.start_date > :today";
                        case ACTIVE -> " AND t.start_date <= :today AND (t.end_date IS NULL OR t.end_date >= :today)";
                        case ENDED -> " AND t.end_date < :today";
                    });
        }
        String pattern = AdminSearchTerms.textPattern(filter.keyword());
        if (pattern != null) {
            params.put("pattern", pattern);
            where.append(
                    " AND (lower(t.name) LIKE :pattern ESCAPE '!'"
                            + " OR lower(CASE WHEN r.room_id IS NULL THEN '' ELSE coalesce(r.name, '주차') END) LIKE :pattern ESCAPE '!'");
            String phone = AdminSearchTerms.phonePattern(filter.keyword());
            if (phone != null) {
                params.put("phonePattern", phone);
                where.append(
                        " OR replace(replace(replace(replace(replace(t.phone, '-', ''), ' ', ''), '(', ''), ')', ''), '+', '') LIKE :phonePattern ESCAPE '!'");
            }
            Long id = AdminSearchTerms.exactId(filter.keyword());
            if (id != null) {
                params.put("keywordId", id);
                where.append(" OR t.tenant_id=:keywordId");
            }
            where.append(")");
        }
        String from = """
                FROM tenants t
                LEFT JOIN rooms r ON r.room_id=t.room_id AND r.user_id=:userId
                  AND r.property_id=t.property_id AND r.created_at<=:cutoff
                LEFT JOIN properties p ON p.property_id=t.property_id AND p.user_id=:userId AND p.created_at<=:cutoff
                LEFT JOIN users u ON u.user_id=t.user_id AND u.user_id=:userId AND u.created_at<=:cutoff
                """ + where;
        Map<String, Object> pageParams = new HashMap<>(params);
        pageParams.put("limit", sortedPage.getPageSize());
        pageParams.put("offset", sortedPage.getOffset());
        List<AdminUserArchiveTenantRow> rows = jdbcClient
                .sql("""
                SELECT t.tenant_id, t.user_id, t.property_id, t.room_id, t.name, t.phone, t.rent_price, t.maintenance_fee,
                       t.deposit_amount, t.payment_day, t.billing_timing, t.rent_billing_cycle, t.start_date,
                       t.end_date, t.notify_enabled, t.contract_type, t.parking_enabled, t.vehicle_number,
                       t.created_at, t.deleted_at, r.room_id AS retained_room_id, coalesce(r.name, '주차') AS room_number,
                       p.name AS property_name, u.email AS user_email
                """ + from + " ORDER BY " + AdminPageSort.orderBy(sortedPage, SORT_COLUMNS)
                        + " LIMIT :limit OFFSET :offset")
                .params(pageParams)
                .query((rs, index) -> new AdminUserArchiveTenantRow(
                        new AdminUserTenantRow(
                                rs.getObject("tenant_id", Long.class),
                                rs.getObject("user_id", Long.class),
                                rs.getObject("property_id", Long.class),
                                rs.getObject("room_id", Long.class),
                                rs.getString("name"),
                                rs.getString("phone"),
                                rs.getObject("rent_price", Long.class),
                                rs.getObject("maintenance_fee", Long.class),
                                rs.getObject("deposit_amount", Long.class),
                                rs.getObject("payment_day", Integer.class),
                                AdminBillingTiming.valueOf(rs.getString("billing_timing")),
                                AdminRentChargeFrequency.valueOf(rs.getString("rent_billing_cycle")),
                                rs.getObject("start_date", LocalDate.class),
                                rs.getObject("end_date", LocalDate.class),
                                rs.getObject("notify_enabled", Boolean.class),
                                AdminContractType.valueOf(rs.getString("contract_type")),
                                rs.getObject("parking_enabled", Boolean.class),
                                rs.getString("vehicle_number")),
                        rs.getObject("retained_room_id", Long.class) == null ? null : rs.getString("room_number"),
                        rs.getString("property_name"),
                        rs.getString("user_email"),
                        rs.getObject("created_at", LocalDateTime.class),
                        rs.getObject("deleted_at", LocalDateTime.class)))
                .list();
        return PageableExecutionUtils.getPage(
                rows,
                sortedPage,
                () -> jdbcClient
                        .sql("SELECT count(*) " + from)
                        .params(params)
                        .query(Long.class)
                        .single());
    }

    private static void addEqual(
            StringBuilder where, Map<String, Object> params, String column, String key, Object value) {
        if (value == null) return;
        where.append(" AND ").append(column).append("=:").append(key);
        params.put(key, value);
    }
}

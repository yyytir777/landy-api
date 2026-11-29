package com.landy.admin.infra.persistence;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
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
import com.landy.admin.application.readmodel.AdminTenantSearchRow;
import com.landy.admin.application.readmodel.AdminUserTenantRow;
import com.landy.admin.domain.type.AdminBillingTiming;
import com.landy.admin.domain.type.AdminContractType;
import com.landy.admin.domain.type.AdminRentChargeFrequency;
import com.landy.admin.implementation.AdminPageSort;
import com.landy.admin.implementation.AdminSearchTerms;

/**
 * 사용자 상세 화면의 임차인 목록과 호실 표시명을 읽는다. 쓰기는 하지 않는다.
 *
 * <p>임차인·호실 행은 임대 영역이 소유하므로 엔티티를 매핑하지 않고 필요한 컬럼만 SQL로 읽는다. 페이지는 Spring Data 파생 쿼리와 같이
 * 첫 페이지가 다 차지 않으면 count를 생략하는 규칙으로 만든다.
 */
@Repository
public class AdminUserTenantQueryRepository {

    private static final Map<String, String> SORT_COLUMNS =
            Map.of("tenantId", "t.tenant_id", "createdAt", "t.created_at");

    private final JdbcClient jdbcClient;

    public AdminUserTenantQueryRepository(DataSource dataSource) {
        this.jdbcClient = JdbcClient.create(dataSource);
    }

    /** 전역·사용자·건물 화면이 같은 검색 조건과 정확한 filtered count를 사용하는 임차인 projection이다. */
    public Page<AdminTenantSearchRow> search(AdminTenantSearchFilter filter, LocalDate today, Pageable pageable) {
        StringBuilder where = new StringBuilder(" WHERE t.deleted_at IS NULL");
        Map<String, Object> params = new HashMap<>();
        addEqual(where, params, "t.user_id", "userId", filter.userId());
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
            where.append(" AND (lower(t.name) LIKE :pattern ESCAPE '!'"
                    + " OR lower(coalesce(r.name, '주차')) LIKE :pattern ESCAPE '!'");
            String phonePattern = AdminSearchTerms.phonePattern(filter.keyword());
            if (phonePattern != null) {
                params.put("phonePattern", phonePattern);
                where.append(
                        " OR replace(replace(replace(replace(replace(t.phone, '-', ''), ' ', ''), '(', ''), ')', ''), '+', '')"
                                + " LIKE :phonePattern ESCAPE '!'");
            }
            Long keywordId = AdminSearchTerms.exactId(filter.keyword());
            if (keywordId != null) {
                params.put("keywordId", keywordId);
                where.append(" OR t.tenant_id = :keywordId");
            }
            where.append(")");
        }
        String from = """
                FROM tenants t
                LEFT JOIN rooms r ON r.room_id = t.room_id AND r.deleted_at IS NULL
                LEFT JOIN properties p ON p.property_id = t.property_id AND p.deleted_at IS NULL
                LEFT JOIN users u ON u.user_id = t.user_id AND u.deleted_at IS NULL
                """ + where;
        Map<String, Object> pageParams = new HashMap<>(params);
        pageParams.put("limit", pageable.getPageSize());
        pageParams.put("offset", pageable.getOffset());
        List<AdminTenantSearchRow> content = jdbcClient
                .sql("""
                        SELECT t.tenant_id, t.user_id, t.property_id, t.room_id, t.name, t.phone, t.rent_price,
                               t.maintenance_fee, t.deposit_amount, t.payment_day, t.billing_timing,
                               t.rent_billing_cycle, t.start_date, t.end_date, t.notify_enabled,
                               t.contract_type, t.parking_enabled, t.vehicle_number, t.due_alimtalk_enabled,
                               r.room_id AS active_room_id, coalesce(r.name, '주차') AS room_number,
                               p.name AS property_name, u.email AS user_email
                        """ + from + " ORDER BY " + AdminPageSort.orderBy(pageable, SORT_COLUMNS)
                        + " LIMIT :limit OFFSET :offset")
                .params(pageParams)
                .query((rs, rowNumber) -> new AdminTenantSearchRow(
                        tenantRow(rs, rowNumber),
                        rs.getObject("active_room_id", Long.class) == null ? null : rs.getString("room_number"),
                        rs.getString("property_name"),
                        rs.getString("user_email"),
                        rs.getBoolean("due_alimtalk_enabled")))
                .list();
        return PageableExecutionUtils.getPage(
                content,
                pageable,
                () -> jdbcClient
                        .sql("SELECT count(*) " + from)
                        .params(params)
                        .query(Long.class)
                        .single());
    }

    private static void addEqual(
            StringBuilder where, Map<String, Object> params, String column, String key, Object value) {
        if (value == null) return;
        where.append(" AND ").append(column).append(" = :").append(key);
        params.put(key, value);
    }

    private static AdminUserTenantRow tenantRow(ResultSet resultSet, int rowNumber) throws SQLException {
        return new AdminUserTenantRow(
                resultSet.getObject("tenant_id", Long.class),
                resultSet.getObject("user_id", Long.class),
                resultSet.getObject("property_id", Long.class),
                resultSet.getObject("room_id", Long.class),
                resultSet.getString("name"),
                resultSet.getString("phone"),
                resultSet.getObject("rent_price", Long.class),
                resultSet.getObject("maintenance_fee", Long.class),
                resultSet.getObject("deposit_amount", Long.class),
                resultSet.getObject("payment_day", Integer.class),
                AdminBillingTiming.valueOf(resultSet.getString("billing_timing")),
                AdminRentChargeFrequency.valueOf(resultSet.getString("rent_billing_cycle")),
                resultSet.getObject("start_date", LocalDate.class),
                resultSet.getObject("end_date", LocalDate.class),
                resultSet.getObject("notify_enabled", Boolean.class),
                AdminContractType.valueOf(resultSet.getString("contract_type")),
                resultSet.getObject("parking_enabled", Boolean.class),
                resultSet.getString("vehicle_number"));
    }
}

package com.landy.admin.infra.persistence;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import javax.sql.DataSource;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.support.PageableExecutionUtils;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import com.landy.admin.application.readmodel.AdminUserFcmTokenRow;
import com.landy.admin.domain.type.AdminPlatform;
import com.landy.admin.implementation.AdminPageSort;

/**
 * 사용자 목록의 등록 OS와 상세 화면의 기기 토큰 목록을 읽는다. 쓰기는 하지 않는다.
 *
 * <p>토큰 행은 알림 영역이 소유하므로 엔티티를 매핑하지 않고 필요한 컬럼만 SQL로 읽는다. 페이지는 Spring Data 파생 쿼리와 같이 첫
 * 페이지가 다 차지 않으면 count를 생략하는 규칙으로 만든다.
 */
@Repository
public class AdminUserFcmTokenQueryRepository {

    private static final Map<String, String> SORT_COLUMNS =
            Map.of("fcmTokenId", "fcm_token_id", "createdAt", "created_at", "updatedAt", "updated_at");

    private final JdbcClient jdbcClient;

    public AdminUserFcmTokenQueryRepository(DataSource dataSource) {
        this.jdbcClient = JdbcClient.create(dataSource);
    }

    /** 사용자 목록에 포함된 ID만 한 번 조회하며, 동일 OS 토큰 여러 개는 하나로 묶는다. 토큰 없는 ID는 결과에 없다. */
    public Map<Long, List<AdminPlatform>> findActivePlatformsByUserIds(List<Long> userIds) {
        if (userIds.isEmpty()) return Map.of();
        List<UserPlatform> rows = jdbcClient
                .sql("""
                        SELECT DISTINCT f.user_id, f.platform
                        FROM fcm_tokens f
                        WHERE f.user_id IN (:userIds) AND f.deleted_at IS NULL
                          AND exists (select 1 from users u where u.user_id=f.user_id and u.deleted_at IS NULL)
                        ORDER BY f.user_id, f.platform
                        """)
                .param("userIds", userIds)
                .query((resultSet, rowNumber) -> new UserPlatform(
                        resultSet.getObject("user_id", Long.class),
                        AdminPlatform.valueOf(resultSet.getString("platform"))))
                .list();
        Map<Long, List<AdminPlatform>> platforms = new HashMap<>();
        for (UserPlatform row : rows) {
            platforms
                    .computeIfAbsent(row.userId(), ignored -> new ArrayList<>())
                    .add(row.platform());
        }
        return platforms;
    }

    private record UserPlatform(Long userId, AdminPlatform platform) {}

    /** 삭제되지 않은 토큰을 허용된 전체 정렬 뒤 페이지로 나누며, 같은 시각은 토큰 ID로 순서를 고정한다. */
    public Page<AdminUserFcmTokenRow> findActiveByUserId(Long userId, Pageable pageable) {
        return findActiveByUserId(userId, null, null, null, pageable);
    }

    /** 사용자 범위 안에서 플랫폼·구독·정확 토큰 ID를 검색하며 count에도 같은 조건을 적용한다. */
    public Page<AdminUserFcmTokenRow> findActiveByUserId(
            Long userId, Long fcmTokenId, AdminPlatform platform, Boolean subscribed, Pageable pageable) {
        Pageable sortedPage =
                AdminPageSort.normalize(pageable, Sort.by(Sort.Direction.DESC, "fcmTokenId"), SORT_COLUMNS.keySet());
        StringBuilder where = new StringBuilder(" WHERE user_id = :userId AND deleted_at IS NULL");
        Map<String, Object> params = new HashMap<>();
        params.put("userId", userId);
        if (fcmTokenId != null) {
            where.append(" AND fcm_token_id = :fcmTokenId");
            params.put("fcmTokenId", fcmTokenId);
        }
        if (platform != null) {
            where.append(" AND platform = :platform");
            params.put("platform", platform.name());
        }
        if (subscribed != null) {
            where.append(" AND silent_wakeup_subscribed = :subscribed");
            params.put("subscribed", subscribed);
        }
        Map<String, Object> pageParams = new HashMap<>(params);
        pageParams.put("limit", sortedPage.getPageSize());
        pageParams.put("offset", sortedPage.getOffset());
        List<AdminUserFcmTokenRow> content = jdbcClient
                .sql("""
                        SELECT fcm_token_id, user_id, value, platform, silent_wakeup_subscribed, created_at, updated_at
                        FROM fcm_tokens
                        """ + where + " ORDER BY " + AdminPageSort.orderBy(sortedPage, SORT_COLUMNS)
                        + " LIMIT :limit OFFSET :offset")
                .params(pageParams)
                .query(AdminUserFcmTokenQueryRepository::tokenRow)
                .list();
        return PageableExecutionUtils.getPage(
                content,
                sortedPage,
                () -> jdbcClient
                        .sql("SELECT count(*) FROM fcm_tokens" + where)
                        .params(params)
                        .query(Long.class)
                        .single());
    }

    private static AdminUserFcmTokenRow tokenRow(ResultSet resultSet, int rowNumber) throws SQLException {
        return new AdminUserFcmTokenRow(
                resultSet.getObject("fcm_token_id", Long.class),
                resultSet.getObject("user_id", Long.class),
                resultSet.getString("value"),
                AdminPlatform.valueOf(resultSet.getString("platform")),
                resultSet.getObject("silent_wakeup_subscribed", Boolean.class),
                resultSet.getObject("created_at", LocalDateTime.class),
                resultSet.getObject("updated_at", LocalDateTime.class));
    }
}

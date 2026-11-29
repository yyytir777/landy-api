package com.landy.admin.application;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.admin.application.dto.AdminTenantDetail;
import com.landy.admin.application.dto.AdminTenantListResponse;
import com.landy.admin.application.dto.AdminTenantSummary;
import com.landy.admin.application.dto.AdminUpdateTenantCommand;
import com.landy.admin.application.readmodel.AdminTenantSearchFilter;
import com.landy.admin.domain.entity.AdminTenant;
import com.landy.admin.implementation.AdminRoomNameReader;
import com.landy.admin.implementation.AdminTenantDueAlimtalkWriter;
import com.landy.admin.implementation.AdminTenantReader;
import com.landy.admin.implementation.AdminTenantRemover;
import com.landy.admin.implementation.AdminTenantSearchReader;
import com.landy.admin.implementation.AdminTenantUpdater;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class AdminTenantService {

    private final JdbcClient jdbcClient;
    private final AdminTenantReader adminTenantReader;
    private final AdminRoomNameReader adminRoomNameReader;
    private final AdminTenantUpdater adminTenantUpdater;
    private final AdminTenantRemover adminTenantRemover;
    private final AdminTenantDueAlimtalkWriter adminTenantDueAlimtalkWriter;
    private final AdminTenantSearchReader adminTenantSearchReader;

    /** 전역·사용자별·건물별 화면과 같은 필터 및 관계 식별정보로 조회한다. */
    public AdminTenantListResponse getTenants(AdminTenantSearchFilter filter, Pageable pageable) {
        Page<AdminTenantSummary> tenantSummaries =
                adminTenantSearchReader.search(filter, pageable).map(AdminTenantSummary::fromSearch);
        return AdminTenantListResponse.from(tenantSummaries);
    }

    /** 삭제되지 않은 임차인의 계약 상세와 호실명을 함께 제공한다. */
    public AdminTenantDetail getTenantDetail(Long tenantId) {
        AdminTenant tenant = adminTenantReader.requireActive(tenantId);
        String roomName = adminRoomNameReader.resolve(tenant.getRoomId());
        CurrentTenantIdentity identity = jdbcClient
                .sql("""
                        SELECT p.name AS property_name, p.address AS property_address,
                               u.email AS user_email, u.phone AS user_phone
                        FROM tenants t
                        LEFT JOIN properties p ON p.property_id = t.property_id AND p.deleted_at IS NULL
                        LEFT JOIN users u ON u.user_id = t.user_id AND u.deleted_at IS NULL
                        WHERE t.tenant_id = :tenantId AND t.deleted_at IS NULL
                        """)
                .param("tenantId", tenantId)
                .query((row, number) -> new CurrentTenantIdentity(
                        row.getString("property_name"), row.getString("property_address"),
                        row.getString("user_email"), row.getString("user_phone")))
                .optional()
                .orElse(new CurrentTenantIdentity(null, null, null, null));
        return AdminTenantDetail.from(
                tenant,
                roomName,
                identity.propertyName(),
                identity.propertyAddress(),
                identity.userEmail(),
                identity.userPhone());
    }

    private record CurrentTenantIdentity(
            String propertyName, String propertyAddress, String userEmail, String userPhone) {}

    /**
     * 임차인 계약을 사용자 경로의 소유자 수정과 같은 규칙으로 바꾼다. 납부일 알림톡 수신 설정은 같은 트랜잭션에서 계약 수정 뒤에
     * 바꾸며, 생략하면 유지한다.
     */
    @Transactional
    public void updateTenant(Long tenantId, AdminUpdateTenantCommand command, Boolean dueAlimtalkEnabled) {
        adminTenantUpdater.update(tenantId, command);
        if (dueAlimtalkEnabled != null) {
            adminTenantDueAlimtalkWriter.updateDueAlimtalk(tenantId, dueAlimtalkEnabled);
        }
    }

    /** 임차인 계약을 사용자 경로의 계약 삭제와 같은 정리 정책으로 삭제한다. 청구·납부 이력은 보존한다. */
    @Transactional
    public void deleteTenant(Long tenantId) {
        adminTenantRemover.remove(tenantId);
    }
}

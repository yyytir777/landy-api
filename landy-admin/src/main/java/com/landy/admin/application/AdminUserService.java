package com.landy.admin.application;

import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.admin.application.dto.AdminImpersonationTokenResponse;
import com.landy.admin.application.dto.AdminUpdateAlimtalkEnabledCommand;
import com.landy.admin.application.dto.AdminUpdateNotifySettingsCommand;
import com.landy.admin.application.dto.AdminUpdateUserRoleCommand;
import com.landy.admin.application.dto.AdminUserDetail;
import com.landy.admin.application.dto.AdminUserFcmTokenListResponse;
import com.landy.admin.application.dto.AdminUserFcmTokenSummary;
import com.landy.admin.application.dto.AdminUserListResponse;
import com.landy.admin.application.dto.AdminUserSummary;
import com.landy.admin.application.dto.AdminUserTenantListResponse;
import com.landy.admin.application.dto.AdminUserTenantSummary;
import com.landy.admin.application.readmodel.AdminTenantSearchFilter;
import com.landy.admin.application.readmodel.AdminUserAccountState;
import com.landy.admin.application.readmodel.AdminUserFcmTokenRow;
import com.landy.admin.domain.entity.AdminUserAccount;
import com.landy.admin.domain.type.AdminOAuthProvider;
import com.landy.admin.domain.type.AdminPlatform;
import com.landy.admin.domain.type.AdminUserStatus;
import com.landy.admin.domain.type.UserRole;
import com.landy.admin.global.auth.AdminIssuedTokens;
import com.landy.admin.implementation.AdminImpersonationTokenIssuer;
import com.landy.admin.implementation.AdminPageSort;
import com.landy.admin.implementation.AdminTenantSearchReader;
import com.landy.admin.implementation.AdminUserAccessPolicy;
import com.landy.admin.implementation.AdminUserArchiveReader;
import com.landy.admin.implementation.AdminUserDeleter;
import com.landy.admin.implementation.AdminUserReader;
import com.landy.admin.implementation.AdminUserWriter;

@Service
@RequiredArgsConstructor
public class AdminUserService {

    private final AdminUserReader adminUserReader;
    private final AdminUserWriter adminUserWriter;
    private final AdminUserDeleter adminUserDeleter;
    private final AdminImpersonationTokenIssuer adminImpersonationTokenIssuer;
    private final AdminUserAccessPolicy adminUserAccessPolicy;
    private final AdminTenantSearchReader adminTenantSearchReader;
    private final AdminUserArchiveReader adminUserArchiveReader;

    /** 선택한 계정 상태의 이메일·전화번호·ID 검색을 기존 가입 조건과 페이지 제한 안에서 수행한다. */
    @Transactional(readOnly = true)
    public AdminUserListResponse getUsers(
            Long userId,
            String keyword,
            AdminOAuthProvider provider,
            AdminUserStatus status,
            UserRole role,
            AdminUserAccountState accountState,
            Pageable pageable) {
        Pageable normalizedPage = adminUserReader.normalizePage(pageable);
        Page<AdminUserAccount> userPage =
                adminUserReader.findUsers(userId, keyword, provider, status, role, accountState, normalizedPage);
        List<Long> userIds =
                userPage.getContent().stream().map(AdminUserAccount::getUserId).toList();
        Map<Long, List<AdminPlatform>> fcmPlatforms = adminUserReader.findFcmPlatforms(userIds);
        Page<AdminUserSummary> userSummaries = userPage.map(
                user -> AdminUserSummary.from(user, fcmPlatforms.getOrDefault(user.getUserId(), List.of())));
        return AdminUserListResponse.from(userSummaries);
    }

    /** 탈퇴 계정도 현재 보존된 설정·식별정보와 탈퇴 시각을 읽을 수 있다. 변경 허용은 확대하지 않는다. */
    @Transactional(readOnly = true)
    public AdminUserDetail getUserDetail(Long userId) {
        AdminUserAccount user = adminUserReader.requireReadable(userId);
        return AdminUserDetail.from(user);
    }

    /** 사용자 존재 검증 뒤 전역 목록과 같은 검색 규칙을 소유 임차인에 적용한다. */
    @Transactional(readOnly = true)
    public AdminUserTenantListResponse getUserTenants(Long userId, AdminTenantSearchFilter filter, Pageable pageable) {
        AdminUserAccount user = adminUserReader.requireReadable(userId);
        // URL 경로의 사용자 범위는 필터 객체로 덮어쓸 수 없다.
        AdminTenantSearchFilter scoped = new AdminTenantSearchFilter(
                userId,
                filter.tenantId(),
                filter.propertyId(),
                filter.keyword(),
                filter.contractType(),
                filter.contractStatus(),
                filter.notifyEnabled(),
                filter.startDate(),
                filter.endDate());
        Page<AdminUserTenantSummary> tenantSummaries = user.isDeleted()
                ? adminUserArchiveReader.tenants(user, scoped, pageable)
                : adminTenantSearchReader.search(scoped, pageable).map(AdminUserTenantSummary::fromSearch);
        return AdminUserTenantListResponse.from(tenantSummaries);
    }

    /** 대상 사용자 존재를 확인한 뒤 삭제되지 않은 등록 토큰을 조회해 기기별 알림 문제를 점검하게 한다. */
    @Transactional(readOnly = true)
    public AdminUserFcmTokenListResponse getUserFcmTokens(
            Long userId, Long fcmTokenId, AdminPlatform platform, Boolean subscribed, Pageable pageable) {
        AdminUserAccount user = adminUserReader.requireReadable(userId);
        Pageable normalizedPage = AdminPageSort.normalize(
                pageable, Sort.by(Sort.Direction.DESC, "fcmTokenId"), Set.of("fcmTokenId", "createdAt", "updatedAt"));
        if (user.isDeleted()) {
            // 정상 탈퇴는 토큰을 물리 폐기한다. 과거 불완전 정리의 잔존 토큰도 읽기 응답에 노출하지 않는다.
            return AdminUserFcmTokenListResponse.from(new PageImpl<>(List.of(), normalizedPage, 0));
        }
        Page<AdminUserFcmTokenRow> fcmTokenPage =
                adminUserReader.findTokens(userId, fcmTokenId, platform, subscribed, normalizedPage);
        Page<AdminUserFcmTokenSummary> fcmTokenSummaries = fcmTokenPage.map(AdminUserFcmTokenSummary::from);
        return AdminUserFcmTokenListResponse.from(fcmTokenSummaries);
    }

    /** 관리자 본인의 역할 변경을 먼저 차단한 뒤 대상 사용자의 권한을 변경한다. */
    @Transactional
    public void updateUserRole(Long adminId, Long userId, AdminUpdateUserRoleCommand command) {
        UserRole role = command.role();
        adminUserAccessPolicy.requireRoleChangeAllowed(adminId, userId);
        adminUserWriter.changeRole(userId, role);
    }

    /** 사용자 알림 설정 변경. 미전달 null과 명시적 false를 그대로 반영하고 알림톡 설정은 유지한다. */
    @Transactional
    public void updateNotifySettings(Long userId, AdminUpdateNotifySettingsCommand command) {
        adminUserWriter.updateNotificationSettings(
                userId,
                command.notifyDue(),
                command.notifyOverdue(),
                command.notifyContractExpiry(),
                command.notifyContractStart(),
                null);
    }

    /**
     * 계정 단위로 세입자 알림톡을 차단하거나 푼다. 임대인이 임차인별로 켜 둔 수신 설정은 지우지 않고 계정 전체의 발송만
     * 멈추므로, 차단을 풀면 이전 설정이 그대로 돌아온다. 차단 중에도 임대인 화면의 미리보기는 차단 사유를 보여 준다.
     */
    @Transactional
    public void updateAlimtalkEnabled(Long userId, AdminUpdateAlimtalkEnabledCommand command) {
        adminUserWriter.updateNotificationSettings(userId, null, null, null, null, command.alimtalkEnabled());
    }

    /**
     * 사용자 본인 탈퇴와 같은 범위로 계정과 소유 데이터를 삭제한다.
     * Apple 유저는 토큰 철회를 best-effort로 시도한다. 철회(외부 I/O)가 트랜잭션 안에
     * 갇히지 않아야 한다. SUPPORTS는 호출자 트랜잭션이 있으면 참여하며, 현재 유일한 운영 호출자는
     * 트랜잭션 없는 AdminUserController다. 로컬 삭제는 AdminUserDeleter가 호출하는
     * AdminUserDeletionWriter의 내부 트랜잭션이 수행한다.
     */
    @Transactional(propagation = Propagation.SUPPORTS)
    public void deleteUser(Long adminId, Long userId) {
        adminUserAccessPolicy.requireDeletionAllowed(adminId, userId);
        adminUserDeleter.delete(userId);
    }

    /**
     * 특정 유저의 실제 access/refresh 토큰 발급 (impersonation).
     * 발급된 refresh는 대상 유저의 DB 저장소에 저장되므로, 이 토큰으로 logout을 호출하면
     * 유저의 모든 세션이 종료된다. 다른 ADMIN 계정 대상 발급은 거부한다. 사용자의 실제 로그인이 아니므로 로그인 이벤트는 남기지 않는다.
     */
    @Transactional
    public AdminImpersonationTokenResponse issueImpersonationTokens(Long adminId, Long userId) {
        AdminUserAccount user = adminUserReader.requireActive(userId);
        adminUserAccessPolicy.authorizeImpersonation(adminId, userId, user);
        AdminIssuedTokens issuedTokens = adminImpersonationTokenIssuer.issue(userId);
        return AdminImpersonationTokenResponse.from(issuedTokens);
    }
}

package com.landy.admin.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;

import com.landy.admin.application.dto.AdminUpdateUserRoleCommand;
import com.landy.admin.application.dto.AdminUserListResponse;
import com.landy.admin.application.dto.AdminUserSummary;
import com.landy.admin.application.readmodel.AdminUserAccountState;
import com.landy.admin.domain.entity.AdminUserAccount;
import com.landy.admin.domain.type.AdminPlatform;
import com.landy.admin.domain.type.UserRole;
import com.landy.admin.implementation.AdminImpersonationTokenIssuer;
import com.landy.admin.implementation.AdminTenantSearchReader;
import com.landy.admin.implementation.AdminUserAccessPolicy;
import com.landy.admin.implementation.AdminUserDeleter;
import com.landy.admin.implementation.AdminUserReader;
import com.landy.admin.implementation.AdminUserWriter;
import com.landy.admin.infra.persistence.AdminUserAccountRepository;
import com.landy.admin.infra.persistence.AdminUserFcmTokenQueryRepository;

@ExtendWith(MockitoExtension.class)
class AdminUserServiceTest {

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private static final Instant NOW = Instant.parse("2026-10-01T01:00:00Z");

    @Mock
    private AdminUserAccountRepository accountRepository;

    @Mock
    private AdminUserFcmTokenQueryRepository fcmTokenRepository;

    @Mock
    private AdminUserDeleter adminUserDeleter;

    @Mock
    private AdminImpersonationTokenIssuer impersonationTokenIssuer;

    private AdminUserService adminUserService;

    @BeforeEach
    void wireBusinessSteps() {
        AdminUserReader reader = new AdminUserReader(accountRepository, fcmTokenRepository);
        adminUserService = new AdminUserService(
                reader,
                new AdminUserWriter(reader, accountRepository, Clock.fixed(NOW, SEOUL)),
                adminUserDeleter,
                impersonationTokenIssuer,
                new AdminUserAccessPolicy(),
                mock(AdminTenantSearchReader.class),
                mock(com.landy.admin.implementation.AdminUserArchiveReader.class));
    }

    @Test
    void userListEnrichesOnlyThePageInOneBatchWithoutChangingPagination() {
        AdminUserAccount withTokens = mock(AdminUserAccount.class);
        AdminUserAccount withoutTokens = mock(AdminUserAccount.class);
        when(withTokens.getUserId()).thenReturn(2L);
        when(withoutTokens.getUserId()).thenReturn(1L);
        PageRequest normalizedPage = PageRequest.of(1, 2, Sort.by(Sort.Direction.DESC, "userId"));
        when(accountRepository.findAllBySearchFilter(null, null, null, null, null, null, null, false, normalizedPage))
                .thenReturn(new PageImpl<>(List.of(withTokens, withoutTokens), normalizedPage, 7));
        when(fcmTokenRepository.findActivePlatformsByUserIds(List.of(2L, 1L)))
                .thenReturn(Map.of(2L, List.of(AdminPlatform.ANDROID, AdminPlatform.IOS)));

        AdminUserListResponse response = adminUserService.getUsers(
                null, null, null, null, null, AdminUserAccountState.ACTIVE, PageRequest.of(1, 2));

        assertThat(response.users()).extracting(AdminUserSummary::userId).containsExactly(2L, 1L);
        assertThat(response.users())
                .extracting(AdminUserSummary::fcmPlatforms)
                .containsExactly(List.of(AdminPlatform.ANDROID, AdminPlatform.IOS), List.of());
        assertThat(response.page()).isEqualTo(1);
        assertThat(response.size()).isEqualTo(2);
        assertThat(response.totalElements()).isEqualTo(7);
        verify(fcmTokenRepository).findActivePlatformsByUserIds(List.of(2L, 1L));
        verifyNoMoreInteractions(fcmTokenRepository);
    }

    @Test
    void roleCommandWritesOnlyRoleWithAuditClockTime() {
        when(accountRepository.existsByUserIdAndDeletedAtIsNull(2L)).thenReturn(true);

        adminUserService.updateUserRole(1L, 2L, new AdminUpdateUserRoleCommand(UserRole.ADMIN));

        verify(accountRepository).updateRole(2L, UserRole.ADMIN, LocalDateTime.ofInstant(NOW, SEOUL));
    }
}

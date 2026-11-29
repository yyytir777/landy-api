package com.landy.admin.implementation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;

import com.landy.admin.global.exception.AdminErrorCode;
import com.landy.admin.global.exception.AdminException;
import com.landy.admin.infra.persistence.AdminUserAccountRepository;
import com.landy.admin.infra.persistence.AdminUserFcmTokenQueryRepository;

class AdminUserReaderTest {

    private final AdminUserAccountRepository adminUserAccountRepository = mock(AdminUserAccountRepository.class);
    private final AdminUserReader adminUserReader =
            new AdminUserReader(adminUserAccountRepository, mock(AdminUserFcmTokenQueryRepository.class));

    @Test
    void emptyOwnerIdsDoNotIssueAnInQuery() {
        assertThat(adminUserReader.findEmails(List.of())).isEmpty();
        verifyNoInteractions(adminUserAccountRepository);
    }

    @Test
    void missingOrDeletedUserIsReportedAsUserNotFound() {
        when(adminUserAccountRepository.findByUserIdAndDeletedAtIsNull(3L)).thenReturn(Optional.empty());
        when(adminUserAccountRepository.existsByUserIdAndDeletedAtIsNull(3L)).thenReturn(false);

        assertThatThrownBy(() -> adminUserReader.requireActive(3L))
                .isInstanceOf(AdminException.class)
                .extracting("errorCode")
                .isEqualTo(AdminErrorCode.USER_NOT_FOUND);
        assertThatThrownBy(() -> adminUserReader.requireActiveExists(3L))
                .isInstanceOf(AdminException.class)
                .extracting("errorCode")
                .isEqualTo(AdminErrorCode.USER_NOT_FOUND);
    }
}

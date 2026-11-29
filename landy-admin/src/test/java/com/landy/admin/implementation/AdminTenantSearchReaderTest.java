package com.landy.admin.implementation;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;

import com.landy.admin.application.readmodel.AdminTenantSearchFilter;
import com.landy.admin.application.readmodel.AdminTenantSearchRow;
import com.landy.admin.global.exception.AdminErrorCode;
import com.landy.admin.global.exception.AdminException;
import com.landy.admin.infra.persistence.AdminUserTenantQueryRepository;

class AdminTenantSearchReaderTest {

    private final AdminUserTenantQueryRepository repository = mock(AdminUserTenantQueryRepository.class);
    private final Clock clock = Clock.fixed(Instant.parse("2026-10-04T15:00:00Z"), ZoneId.of("Asia/Seoul"));
    private final AdminTenantSearchReader reader = new AdminTenantSearchReader(repository, clock);
    private final AdminTenantSearchFilter filter =
            new AdminTenantSearchFilter(null, null, null, null, null, null, null, null, null);

    @Test
    void contractStatusUsesTheSeoulDateAndClampsPagesWithoutChangingTheRequestedPage() {
        when(repository.search(eq(filter), any(), any())).thenReturn(new PageImpl<>(List.of()));

        reader.search(filter, PageRequest.of(2, 500));

        verify(repository)
                .search(
                        filter,
                        LocalDate.of(2026, 10, 5),
                        PageRequest.of(2, 100, Sort.by(Sort.Direction.DESC, "tenantId")));
    }

    @Test
    void explicitCreationTimeSortKeepsThePageAndUsesTheSameDirectionForTenantId() {
        when(repository.search(eq(filter), any(), any())).thenReturn(new PageImpl<>(List.of()));

        reader.search(filter, PageRequest.of(2, 500, Sort.by(Sort.Direction.ASC, "createdAt")));

        verify(repository)
                .search(
                        filter,
                        LocalDate.of(2026, 10, 5),
                        PageRequest.of(2, 100, Sort.by(Sort.Order.asc("createdAt"), Sort.Order.asc("tenantId"))));
    }

    @Test
    void unknownSortFailsBeforeTenantQuerying() {
        assertThatThrownBy(() -> reader.search(filter, PageRequest.of(0, 20, Sort.by("userId"))))
                .isInstanceOf(AdminException.class)
                .extracting("errorCode")
                .isEqualTo(AdminErrorCode.QUERY_PARAM_INVALID);
        verifyNoInteractions(repository);
    }

    @Test
    void missingActiveRoomStillFailsInsteadOfReturningAnIncompleteTenantIdentity() {
        when(repository.search(eq(filter), any(), any()))
                .thenReturn(new PageImpl<>(List.of(new AdminTenantSearchRow(null, null, null, null, false))));

        assertThatThrownBy(() -> reader.search(filter, PageRequest.of(0, 20)))
                .isInstanceOf(AdminException.class)
                .extracting("errorCode")
                .isEqualTo(AdminErrorCode.INTERNAL_ERROR);
    }
}

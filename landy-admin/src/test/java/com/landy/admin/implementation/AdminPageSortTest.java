package com.landy.admin.implementation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;

import com.landy.admin.global.exception.AdminErrorCode;
import com.landy.admin.global.exception.AdminException;

class AdminPageSortTest {

    private static final Sort FALLBACK = Sort.by(Sort.Direction.DESC, "userId");
    private static final Set<String> ALLOWED = Set.of("userId", "createdAt");
    private static final Map<String, String> COLUMNS = Map.of("userId", "u.user_id", "createdAt", "u.created_at");

    @Test
    void absentSortKeepsTheExistingDefaultWhileCappingSizeAndKeepingPage() {
        Pageable normalized = AdminPageSort.normalize(PageRequest.of(3, 250), FALLBACK, ALLOWED);

        assertThat(normalized).isEqualTo(PageRequest.of(3, 100, FALLBACK));
        assertThat(AdminPageSort.orderBy(normalized, COLUMNS)).isEqualTo("u.user_id DESC");
    }

    @Test
    void creationTimeAscendingUsesAscendingUniqueIdForStablePages() {
        Pageable normalized = AdminPageSort.normalize(
                PageRequest.of(2, 20, Sort.by(Sort.Direction.ASC, "createdAt")), FALLBACK, ALLOWED);

        assertThat(normalized.getSort()).isEqualTo(Sort.by(Sort.Order.asc("createdAt"), Sort.Order.asc("userId")));
        assertThat(normalized.getPageNumber()).isEqualTo(2);
        assertThat(AdminPageSort.orderBy(normalized, COLUMNS)).isEqualTo("u.created_at ASC, u.user_id ASC");
    }

    @Test
    void creationTimeDescendingUsesDescendingUniqueIdForStablePages() {
        Pageable normalized = AdminPageSort.normalize(
                PageRequest.of(0, 20, Sort.by(Sort.Direction.DESC, "createdAt")), FALLBACK, ALLOWED);

        assertThat(normalized.getSort()).isEqualTo(Sort.by(Sort.Order.desc("createdAt"), Sort.Order.desc("userId")));
    }

    @Test
    void anExplicitUniqueIdOrderIsKeptWithoutAddingTheSamePropertyAgain() {
        Sort requested = Sort.by(Sort.Order.desc("createdAt"), Sort.Order.asc("userId"), Sort.Order.desc("userId"));
        Pageable normalized = AdminPageSort.normalize(PageRequest.of(0, 20, requested), FALLBACK, ALLOWED);

        assertThat(normalized.getSort()).isEqualTo(Sort.by(Sort.Order.desc("createdAt"), Sort.Order.asc("userId")));
    }

    @Test
    void unknownAndSqlShapedPropertiesAreRejectedBeforeAnyQuery() {
        for (String property : new String[] {"role", "created_at", "userId DESC; DROP TABLE users"}) {
            assertThatThrownBy(
                            () -> AdminPageSort.normalize(PageRequest.of(0, 20, Sort.by(property)), FALLBACK, ALLOWED))
                    .isInstanceOf(AdminException.class)
                    .extracting("errorCode")
                    .isEqualTo(AdminErrorCode.QUERY_PARAM_INVALID);
        }
    }

    @Test
    void sqlExpansionRejectsAnyPropertyWithoutADeclaredServerColumn() {
        assertThatThrownBy(() -> AdminPageSort.orderBy(PageRequest.of(0, 20, Sort.by("u.created_at")), COLUMNS))
                .isInstanceOf(AdminException.class)
                .extracting("errorCode")
                .isEqualTo(AdminErrorCode.QUERY_PARAM_INVALID);
    }
}

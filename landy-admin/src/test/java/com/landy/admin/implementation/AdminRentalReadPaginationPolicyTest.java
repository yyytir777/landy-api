package com.landy.admin.implementation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.time.LocalDate;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;

import com.landy.admin.domain.type.AdminPaymentSource;
import com.landy.admin.global.exception.AdminErrorCode;
import com.landy.admin.global.exception.AdminException;
import com.landy.admin.infra.persistence.AdminPaymentRepository;
import com.landy.admin.infra.persistence.AdminPropertyRepository;
import com.landy.admin.infra.persistence.AdminTenantRepository;

/** 관리자 건물·임차인·납부 조회가 페이지 위치·상한·서버 정렬과 중복 납부 묶음을 보존한다. */
class AdminRentalReadPaginationPolicyTest {

    private static final Pageable REQUESTED_PAGE = PageRequest.of(3, 250);

    @Test
    void propertyListKeepsExactIdLiteralKeywordAndItsDefaultSort() {
        AdminPropertyRepository properties = mock(AdminPropertyRepository.class);
        AdminTenantRepository tenants = mock(AdminTenantRepository.class);
        AdminPropertyReader reader = new AdminPropertyReader(properties, tenants, mock(AdminUserReader.class));

        reader.findProperties(7L, 11L, "  건물  ", PageRequest.of(3, 250));

        ArgumentCaptor<Pageable> propertyPage = ArgumentCaptor.forClass(Pageable.class);
        verify(properties).findAllBySearchFilter(eq(7L), eq(11L), eq("%건물%"), propertyPage.capture());
        assertPage(propertyPage.getValue(), "propertyId");
    }

    @Test
    void blankPropertyKeywordMeansNoKeywordFilter() {
        AdminPropertyRepository properties = mock(AdminPropertyRepository.class);
        AdminPropertyReader reader =
                new AdminPropertyReader(properties, mock(AdminTenantRepository.class), mock(AdminUserReader.class));

        reader.findProperties(null, null, "   ", PageRequest.of(3, 250));

        verify(properties).findAllBySearchFilter(eq(null), eq(null), eq(null), any());
    }

    @Test
    void propertyCreationTimeSortIsAppliedBeforePagingWithAStableIdTieBreak() {
        AdminPropertyRepository properties = mock(AdminPropertyRepository.class);
        AdminPropertyReader reader =
                new AdminPropertyReader(properties, mock(AdminTenantRepository.class), mock(AdminUserReader.class));

        reader.findProperties(7L, null, "건물", PageRequest.of(3, 250, Sort.by(Sort.Direction.ASC, "createdAt")));

        verify(properties)
                .findAllBySearchFilter(
                        7L,
                        null,
                        "%건물%",
                        PageRequest.of(3, 100, Sort.by(Sort.Order.asc("createdAt"), Sort.Order.asc("propertyId"))));
    }

    @Test
    void paymentListRejectsReversedRangeBeforeQueryingAndSortsByLatestId() {
        AdminPaymentRepository payments = mock(AdminPaymentRepository.class);
        AdminPaymentReader reader = new AdminPaymentReader(payments);
        LocalDate august = LocalDate.of(2026, 8, 1);
        LocalDate september = LocalDate.of(2026, 9, 1);

        assertThatThrownBy(() ->
                        reader.findPayments(7L, null, null, null, null, september, august, null, null, REQUESTED_PAGE))
                .isInstanceOf(AdminException.class)
                .extracting("errorCode")
                .isEqualTo(AdminErrorCode.PAYMENT_DATE_RANGE_INVALID);
        assertThatThrownBy(() ->
                        reader.findPayments(7L, null, null, null, null, null, null, september, august, REQUESTED_PAGE))
                .isInstanceOf(AdminException.class)
                .extracting("errorCode")
                .isEqualTo(AdminErrorCode.PAYMENT_DATE_RANGE_INVALID);
        verifyNoInteractions(payments);

        reader.findPayments(
                7L, 9L, 41L, 11L, AdminPaymentSource.INITIALIZED, august, september, august, september, REQUESTED_PAGE);

        ArgumentCaptor<Pageable> page = ArgumentCaptor.forClass(Pageable.class);
        verify(payments)
                .findAllBySearchFilter(
                        eq(7L),
                        eq(9L),
                        eq(41L),
                        eq(11L),
                        eq(AdminPaymentSource.INITIALIZED),
                        eq(august),
                        eq(september),
                        eq(august),
                        eq(september),
                        page.capture());
        assertPage(page.getValue(), "paymentId");
    }

    private void assertPage(Pageable page, String sortProperty) {
        assertThat(page).isEqualTo(PageRequest.of(3, 100, Sort.by(Sort.Direction.DESC, sortProperty)));
    }
}

package com.landy.core.rental.tenant.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.time.LocalDateTime;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.transaction.annotation.Transactional;

import com.landy.core.fixture.TenantFixture;
import com.landy.core.fixture.UserFixture;
import com.landy.core.rental.tenant.domain.entity.Tenant;
import com.landy.core.rental.tenant.implementation.TenantCountReader;
import com.landy.core.rental.tenant.infra.persistence.TenantRepository;
import com.landy.core.support.CoreJpaTest;
import com.landy.core.user.domain.entity.User;
import com.landy.core.user.infra.persistence.UserRepository;

@CoreJpaTest
@Import(TenantCountReader.class)
@Transactional
class TenantCountReaderTest {

    @Autowired
    private TenantCountReader tenantCountReader;

    @Autowired
    private TenantRepository tenantRepository;

    @Autowired
    private UserRepository userRepository;

    @Test
    void countsOnlyTheOwnersUndeletedRegistrationsAcrossPropertiesAndContractPeriods() {
        Long ownerId = userRepository
                .save(UserFixture.builder().email("owner@example.com").build())
                .getUserId();
        Long otherId = userRepository
                .save(UserFixture.builder().email("other@example.com").build())
                .getUserId();
        Long emptyId = userRepository
                .save(UserFixture.builder().email("empty@example.com").build())
                .getUserId();
        tenantRepository.save(
                TenantFixture.builder().userId(ownerId).propertyId(1L).build());
        tenantRepository.save(TenantFixture.builder()
                .userId(ownerId)
                .propertyId(2L)
                .startDate(LocalDate.of(2020, 1, 1))
                .endDate(LocalDate.of(2020, 12, 31))
                .build());
        tenantRepository.save(TenantFixture.builder()
                .userId(ownerId)
                .propertyId(3L)
                .startDate(LocalDate.of(2099, 1, 1))
                .build());
        tenantRepository.save(TenantFixture.builder()
                .userId(ownerId)
                .deletedAt(LocalDateTime.of(2026, 9, 1, 0, 0))
                .build());
        tenantRepository.save(TenantFixture.builder().userId(otherId).build());
        tenantRepository.flush();

        assertThat(tenantCountReader.findRegisteredTenantCount(ownerId)).contains(3L);
        assertThat(tenantCountReader.findRegisteredTenantCount(otherId)).contains(1L);
        assertThat(tenantCountReader.findRegisteredTenantCount(emptyId)).contains(0L);
    }

    @Test
    void deletingTheLastRegistrationMakesTheCountZero() {
        Long userId = userRepository.save(UserFixture.builder().build()).getUserId();
        Tenant tenant = tenantRepository.saveAndFlush(
                TenantFixture.builder().userId(userId).build());
        assertThat(tenantCountReader.findRegisteredTenantCount(userId)).contains(1L);

        tenant.markDeleted(LocalDateTime.of(2026, 9, 10, 0, 0));
        tenantRepository.flush();

        assertThat(tenantCountReader.findRegisteredTenantCount(userId)).contains(0L);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void withdrawnAccountsHaveNoCountToSynchronize(boolean tenantDeleted) {
        User user = userRepository.save(UserFixture.builder().build());
        Tenant tenant = tenantRepository.saveAndFlush(
                TenantFixture.builder().userId(user.getUserId()).build());
        assertThat(tenantCountReader.findRegisteredTenantCount(user.getUserId()))
                .contains(1L);

        LocalDateTime deletedAt = LocalDateTime.of(2026, 9, 10, 0, 0);
        user.markDeleted(deletedAt);
        if (tenantDeleted) {
            tenant.markDeleted(deletedAt);
        }
        userRepository.flush();

        assertThat(tenantCountReader.findRegisteredTenantCount(user.getUserId()))
                .isEmpty();
    }

    @Test
    void missingAccountsHaveNoCountToSynchronize() {
        assertThat(tenantCountReader.findRegisteredTenantCount(Long.MAX_VALUE)).isEmpty();
    }
}

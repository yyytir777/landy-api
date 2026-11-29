package com.landy.core.translation.infra.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import javax.sql.DataSource;

import jakarta.persistence.EntityManagerFactory;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.orm.jpa.JpaTransactionManager;
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean;
import org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.landy.core.fixture.SharedPostgres;
import com.landy.core.translation.domain.entity.TranslationProviderCall;
import com.landy.core.translation.implementation.TranslationAdmission;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;
import com.landy.usecases.translation.application.TranslationRateLimitException;

@SpringJUnitConfig(TranslationAdmissionPostgresTest.AdmissionConfiguration.class)
@Testcontainers(disabledWithoutDocker = true)
class TranslationAdmissionPostgresTest {

    private static final Instant NOW = Instant.parse("2026-11-21T06:00:00Z");

    @Configuration
    @EnableJpaRepositories(basePackageClasses = TranslationCallRepository.class)
    @EnableTransactionManagement
    static class AdmissionConfiguration {
        @Bean
        DataSource dataSource() {
            SharedPostgres.Database database = SharedPostgres.newDatabase();
            DataSource source =
                    new DriverManagerDataSource(database.getJdbcUrl(), database.getUsername(), database.getPassword());
            new ResourceDatabasePopulator(new ClassPathResource("db/migration/V98__add_translation_call_limits.sql"))
                    .execute(source);
            return source;
        }

        @Bean
        LocalContainerEntityManagerFactoryBean entityManagerFactory(DataSource source) {
            var factory = new LocalContainerEntityManagerFactoryBean();
            factory.setDataSource(source);
            factory.setPackagesToScan(TranslationProviderCall.class.getPackageName());
            factory.setJpaVendorAdapter(new HibernateJpaVendorAdapter());
            factory.setJpaPropertyMap(Map.of("hibernate.hbm2ddl.auto", "validate"));
            return factory;
        }

        @Bean
        PlatformTransactionManager transactionManager(EntityManagerFactory factory) {
            return new JpaTransactionManager(factory);
        }

        @Bean
        TranslationAdmission admission(TranslationAdmissionLockRepository locks, TranslationCallRepository calls) {
            Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
            return new TranslationAdmission(locks, calls, clock, 1, 2, 1, Duration.ofSeconds(10));
        }
    }

    @Autowired
    private TranslationAdmission admission;

    @Autowired
    private TranslationCallRepository calls;

    @AfterEach
    void clearCalls() {
        calls.deleteAllInBatch();
    }

    @Test
    void callAtTheDayCutoffIsPurgedAndMinuteAndLeaseLimitsExpireAtTheirBoundaries() {
        Instant yesterday = NOW.minus(Duration.ofDays(1));
        calls.save(new TranslationProviderCall(1L, yesterday, yesterday.plusSeconds(13)));
        calls.save(new TranslationProviderCall(2L, NOW.minusSeconds(60), NOW));

        UUID permit = admission.acquire(2L);

        assertThat(calls.existsById(permit)).isTrue();
        assertThat(calls.count()).isEqualTo(2);
    }

    @Test
    void competingRequestsRespectConcurrencyAccountAndSharedDailyLimits() throws Exception {
        CountDownLatch start = new CountDownLatch(1);
        Callable<UUID> first = () -> acquireConcurrently(1L, start);
        Callable<UUID> second = () -> acquireConcurrently(2L, start);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var firstRequest = executor.submit(first);
            var secondRequest = executor.submit(second);
            start.countDown();
            UUID firstPermit = firstRequest.get(5, TimeUnit.SECONDS);
            UUID secondPermit = secondRequest.get(5, TimeUnit.SECONDS);
            assertThat(java.util.Arrays.asList(firstPermit, secondPermit))
                    .filteredOn(permit -> permit != null)
                    .hasSize(1);
            long admittedOwner = firstPermit != null ? 1L : 2L;
            long waitingOwner = admittedOwner == 1L ? 2L : 1L;
            admission.release(firstPermit != null ? firstPermit : secondPermit);

            assertThatExceptionOfType(TranslationRateLimitException.class)
                    .isThrownBy(() -> admission.acquire(admittedOwner))
                    .extracting(TranslationRateLimitException::getRetryAfterSeconds)
                    .isEqualTo(60L);
            UUID next = admission.acquire(waitingOwner);
            admission.release(next);
            assertThatExceptionOfType(BusinessException.class)
                    .isThrownBy(() -> admission.acquire(3L))
                    .extracting(BusinessException::getErrorCode)
                    .isEqualTo(ErrorCode.TRANSLATION_UNAVAILABLE);
        }
    }

    private UUID acquireConcurrently(long owner, CountDownLatch start) throws InterruptedException {
        if (!start.await(5, TimeUnit.SECONDS)) throw new IllegalStateException("admission race did not start");
        try {
            return admission.acquire(owner);
        } catch (BusinessException rejected) {
            assertThat(rejected.getErrorCode()).isEqualTo(ErrorCode.TRANSLATION_UNAVAILABLE);
            return null;
        }
    }
}

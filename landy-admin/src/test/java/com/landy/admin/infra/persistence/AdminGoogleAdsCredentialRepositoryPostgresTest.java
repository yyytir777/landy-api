package com.landy.admin.infra.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Base64;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.landy.admin.fixture.AdminPostgresFlywayTestFixture;
import com.landy.admin.fixture.AdminSharedPostgres;
import com.landy.admin.infra.googleads.AdminGoogleAdsCredentialCipher;

@Testcontainers(disabledWithoutDocker = true)
class AdminGoogleAdsCredentialRepositoryPostgresTest {
    private static final AdminSharedPostgres.Database POSTGRES = AdminSharedPostgres.newDatabase();

    private static JdbcClient jdbc;

    @BeforeAll
    static void migrate() {
        AdminPostgresFlywayTestFixture.configure()
                .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .locations("classpath:db/migration")
                .load()
                .migrate();
        jdbc = JdbcClient.create(
                new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()));
    }

    @Test
    void savesReplacesAndReloadsEncryptedCredentialsWithoutDuplicatingTheConnection() {
        String key = "a".repeat(64);
        var cipher = new AdminGoogleAdsCredentialCipher(Base64.getEncoder().encodeToString(new byte[32]));
        var repository = new AdminGoogleAdsCredentialRepository(jdbc);
        assertThat(repository.find(key)).isEmpty();
        repository.save(key, cipher.encrypt("old-refresh", key), 7L);
        repository.save(key, cipher.encrypt("new-refresh", key), 8L);
        String stored = new AdminGoogleAdsCredentialRepository(jdbc).find(key).orElseThrow();
        assertThat(stored).doesNotContain("new-refresh").doesNotContain("old-refresh");
        assertThat(cipher.decrypt(stored, key)).isEqualTo("new-refresh");
        assertThat(jdbc.sql("SELECT count(*) FROM admin_google_ads_credentials")
                        .query(Long.class)
                        .single())
                .isEqualTo(1L);
        assertThat(jdbc.sql("SELECT updated_by FROM admin_google_ads_credentials")
                        .query(Long.class)
                        .single())
                .isEqualTo(8L);
        assertThat(repository.find("b".repeat(64))).isEmpty();
    }
}

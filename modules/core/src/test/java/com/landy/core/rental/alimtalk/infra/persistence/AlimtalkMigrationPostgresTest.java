package com.landy.core.rental.alimtalk.infra.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.landy.core.fixture.PostgresFlywayTestFixture;
import com.landy.core.fixture.SharedPostgres;

/**
 * 유료 메시지의 중복 발송을 막는 유일한 장치인 부분 유니크 인덱스를 실제 스키마에서 검증한다.
 *
 * <p>기본 테스트 스위트는 H2 + {@code ddl-auto=create-drop}이고, 규약상 엔티티에 {@code @Index}를 선언하지 않으므로
 * 이 인덱스는 마이그레이션에만 존재한다. 여기서 검증하지 않으면 어디에서도 검증되지 않는다.
 */
@Testcontainers(disabledWithoutDocker = true)
class AlimtalkMigrationPostgresTest {

    private static final SharedPostgres.Database POSTGRES = SharedPostgres.newDatabase();

    private static DriverManagerDataSource dataSource;
    private static JdbcTemplate jdbc;

    @BeforeAll
    static void migrate() {
        dataSource = new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        PostgresFlywayTestFixture.configure().dataSource(dataSource).load().migrate();
        jdbc = new JdbcTemplate(dataSource);
    }

    @BeforeEach
    void clean() {
        jdbc.execute("truncate table alimtalks restart identity");
    }

    @Test
    @DisplayName("기존 세입자의 알림톡 수신 설정은 꺼짐으로 채워진다")
    void existingTenantsDefaultToDisabled() {
        assertThat(jdbc.queryForObject("""
                        select column_default from information_schema.columns
                        where table_name = 'tenants' and column_name = 'due_alimtalk_enabled'
                        """, String.class)).isEqualTo("false");
        assertThat(jdbc.queryForObject("""
                        select is_nullable from information_schema.columns
                        where table_name = 'tenants' and column_name = 'due_alimtalk_enabled'
                        """, String.class)).isEqualTo("NO");
    }

    @Test
    @DisplayName("기존 계정의 알림톡 설정은 켜짐으로 채워진다")
    void existingUsersDefaultToAlimtalkEnabled() {
        // 꺼짐으로 되돌아가면 기존 임대인이 임차인을 켜도 이유 없이 아무것도 나가지 않는다.
        // H2 스위트는 Flyway를 쓰지 않으므로 실제 스키마 기준 검증은 여기에만 있다.
        assertThat(jdbc.queryForObject("""
                        select column_default from information_schema.columns
                        where table_name = 'users' and column_name = 'alimtalk_enabled'
                        """, String.class)).isEqualTo("true");
        assertThat(jdbc.queryForObject("""
                        select is_nullable from information_schema.columns
                        where table_name = 'users' and column_name = 'alimtalk_enabled'
                        """, String.class)).isEqualTo("NO");
    }

    @Test
    @DisplayName("같은 회차·같은 날짜로 두 번 접수할 수 없다")
    void blocksSecondSendForTheSameInstallmentAndDate() {
        insert(AlimtalkFixture.dueOnFifth());

        assertThatThrownBy(() -> insert(AlimtalkFixture.dueOnFifth()))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    @DisplayName("다른 날짜·다른 유형은 서로를 막지 않는다")
    void differentDateOrTypeAreIndependent() {
        insert(AlimtalkFixture.dueOnFifth());

        assertThatCode(() -> {
                    insert("DUE", "2026-09-01", "2026-09-06");
                    insert("OVERDUE", "2026-09-01", "2026-09-05");
                })
                .doesNotThrowAnyException();
    }

    @Test
    @DisplayName("회차가 달라도 같은 세입자에게 같은 날 두 번 보낼 수 없다")
    void blocksSecondSendOnTheSameDayEvenForAnotherInstallment() {
        // 보낸 뒤 그 회차가 완납되면 서버가 보는 가장 오래된 미정산이 다음 달로 옮겨간다.
        // 회차를 키에 넣으면 그때 같은 날 두 번째 고지서가 나간다.
        insert(AlimtalkFixture.dueOnFifth());

        assertThatThrownBy(() -> insert("DUE", "2026-08-01", "2026-09-05"))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    @DisplayName("삭제된 이력은 재발송을 막지 않는다")
    void softDeletedHistoryDoesNotBlockResend() {
        insert(AlimtalkFixture.dueOnFifth());
        jdbc.update("update alimtalks set deleted_at = now()");

        assertThatCode(() -> insert(AlimtalkFixture.dueOnFifth())).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("귀속월은 1일로만, 금액은 양수로만 저장한다")
    void rejectsInvalidBillingMonthAndAmount() {
        assertThatThrownBy(() -> insert("DUE", "2026-09-15", "2026-09-05"))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("""
                        insert into alimtalks
                            (user_id, recipient_type, recipient_id, type, trigger_source, billing_month, target_date,
                             amount, created_at, updated_at)
                        values (1, 'TENANT', 1, 'DUE', 'SCHEDULED', '2026-09-01', '2026-09-05', 0, now(), now())
                        """)).isInstanceOf(DataIntegrityViolationException.class);
    }

    private record TemplateConfiguration(
            String label, String body, String pfId, String templateId, boolean enabled, boolean deleted) {}

    private void insert(String[] row) {
        insert(row[0], row[1], row[2]);
    }

    private void insert(String type, String billingMonth, String targetDate) {
        jdbc.update("""
                insert into alimtalks
                    (user_id, recipient_type, recipient_id, type, trigger_source, billing_month, target_date, amount,
                     created_at, updated_at)
                values (1, 'TENANT', 1, ?, ?, ?::date, ?::date, 500000, now(), now())
                """, type, "DUE".equals(type) ? "SCHEDULED" : "MANUAL", billingMonth, targetDate);
    }

    private static final class AlimtalkFixture {

        private static String[] dueOnFifth() {
            return new String[] {"DUE", "2026-09-01", "2026-09-05"};
        }
    }
}

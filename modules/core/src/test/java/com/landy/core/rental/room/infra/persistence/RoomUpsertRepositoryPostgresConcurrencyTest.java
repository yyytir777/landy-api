package com.landy.core.rental.room.infra.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import javax.sql.DataSource;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.landy.core.fixture.SharedPostgres;

@Testcontainers(disabledWithoutDocker = true)
class RoomUpsertRepositoryPostgresConcurrencyTest {

    private static final SharedPostgres.Database POSTGRES = SharedPostgres.newDatabase();

    private static DataSource dataSource;
    private static JdbcClient jdbcClient;
    private static RoomUpsertRepository roomUpsertRepository;
    private static ExecutorService executor;

    @BeforeAll
    static void migrate() {
        com.landy.core.fixture.PostgresFlywayTestFixture.configure()
                .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .locations("classpath:db/migration")
                .load()
                .migrate();

        dataSource = new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        jdbcClient = JdbcClient.create(dataSource);
        roomUpsertRepository = new RoomUpsertRepository(jdbcClient);
        executor = Executors.newFixedThreadPool(2);
    }

    @AfterAll
    static void stopExecutor() {
        if (executor != null) {
            executor.shutdownNow();
        }
    }

    @BeforeEach
    void cleanRoomRows() throws SQLException {
        try (Connection connection = dataSource.getConnection();
                Statement statement = connection.createStatement()) {
            statement.execute("TRUNCATE TABLE room_memos, tenants, rooms RESTART IDENTITY");
        }
    }

    @Test
    @DisplayName("같은 건물·호실 이름의 동시 upsert는 활성 호실 하나를 공유한다")
    void concurrentUpsertsShareOneActiveRoom() throws Exception {
        CountDownLatch start = new CountDownLatch(1);

        Future<UpsertResult> first = executor.submit(() -> upsertInTransaction(start));
        Future<UpsertResult> second = executor.submit(() -> upsertInTransaction(start));
        start.countDown();

        UpsertResult firstResult = first.get(5, TimeUnit.SECONDS);
        UpsertResult secondResult = second.get(5, TimeUnit.SECONDS);

        assertThat(List.of(firstResult.inserted(), secondResult.inserted())).containsExactlyInAnyOrder(true, false);
        assertThat(firstResult.roomId()).isEqualTo(secondResult.roomId());
        assertThat(countActiveRooms(1L, "101")).isEqualTo(1);
    }

    private UpsertResult upsertInTransaction(CountDownLatch start) {
        TransactionTemplate transaction = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
        return transaction.execute(status -> {
            await(start);
            boolean inserted = roomUpsertRepository.insertActiveIfAbsent(1L, 1L, "101");
            Long roomId = jdbcClient
                    .sql("""
                            SELECT room_id
                            FROM rooms
                            WHERE property_id = :propertyId
                              AND name = :name
                              AND deleted_at IS NULL
                            """)
                    .param("propertyId", 1L)
                    .param("name", "101")
                    .query(Long.class)
                    .single();
            return new UpsertResult(inserted, roomId);
        });
    }

    private int countActiveRooms(Long propertyId, String name) {
        return jdbcClient
                .sql("""
                        SELECT COUNT(*)
                        FROM rooms
                        WHERE property_id = :propertyId
                          AND name = :name
                          AND deleted_at IS NULL
                        """)
                .param("propertyId", propertyId)
                .param("name", name)
                .query(Integer.class)
                .single();
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("동시 upsert 시작을 기다리던 스레드가 중단됐습니다.", exception);
        }
    }

    private record UpsertResult(boolean inserted, Long roomId) {}
}

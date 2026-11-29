package com.landy.contractocr.fixture;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * 테스트 JVM마다 PostgreSQL 서버 하나를 띄우고, 테스트 클래스마다 새 database를 만들어 준다.
 *
 * <p>각 클래스는 빈 database에 지금과 같은 Flyway 마이그레이션을 직접 적용하므로 검증 내용은 클래스별 컨테이너와 같다. 서버는
 * 명시적으로 멈추지 않으며 JVM이 끝나면 Testcontainers Ryuk가 제거한다. contract-ocr는 내부 모듈에 의존하지 않으므로
 * core testFixtures의 {@code SharedPostgres}와 같은 동작을 직접 소유한다.
 */
public final class ContractOcrSharedPostgres {

    /** PostgreSQL 18.6 / PostGIS 3.6.4의 공식 amd64 manifest를 고정한다. */
    public static final String POSTGIS_IMAGE =
            "postgis/postgis:18-3.6-alpine@sha256:2ab991c532f501a92f184f76cd60219a4736607260efb0e6a96ff28f7b3a5228";

    private static final Logger log = LoggerFactory.getLogger(ContractOcrSharedPostgres.class);
    private static final String DATABASE_PREFIX = "landy_";
    private static final AtomicInteger DATABASE_SEQUENCE = new AtomicInteger();

    private static PostgreSQLContainer server;

    private ContractOcrSharedPostgres() {}

    /** 이 클래스만 쓰는 database를 예약한다. 처음 접속 정보를 읽을 때 만든다. */
    public static Database newDatabase() {
        return new Database(DATABASE_PREFIX + DATABASE_SEQUENCE.incrementAndGet());
    }

    private static synchronized PostgreSQLContainer server() {
        if (server == null) {
            PostgreSQLContainer container = new PostgreSQLContainer(
                            DockerImageName.parse(POSTGIS_IMAGE).asCompatibleSubstituteFor("postgres"))
                    // PostGIS 이미지의 초기화 스크립트를 건너뛰어 template1과 새 database에 확장이 없게 둔다.
                    .withTmpFs(Map.of("/docker-entrypoint-initdb.d", "rw"))
                    .withCreateContainerCmdModifier(command -> command.withPlatform("linux/amd64"));
            container.start();
            server = container;
        }
        return server;
    }

    private static String createDatabase(String name) {
        PostgreSQLContainer container = server();
        try (Connection connection = DriverManager.getConnection(
                        container.getJdbcUrl(), container.getUsername(), container.getPassword());
                Statement statement = connection.createStatement()) {
            statement.execute("CREATE DATABASE " + name);
            log.info("PostgreSQL 테스트 database {} 생성 (서버 연결 {}개)", name, clientConnections(statement));
        } catch (SQLException exception) {
            throw new IllegalStateException("PostgreSQL 테스트 database를 만들지 못했다: " + name, exception);
        }
        return "jdbc:postgresql://%s:%d/%s?loggerLevel=OFF"
                .formatted(container.getHost(), container.getMappedPort(PostgreSQLContainer.POSTGRESQL_PORT), name);
    }

    private static int clientConnections(Statement statement) throws SQLException {
        try (ResultSet result =
                statement.executeQuery("SELECT count(*) FROM pg_stat_activity WHERE backend_type = 'client backend'")) {
            result.next();
            return result.getInt(1);
        }
    }

    /** 공유 서버 위의 클래스 전용 database. 기존 컨테이너와 같은 이름의 접속 정보를 제공한다. */
    public static final class Database {

        private final String name;
        private String jdbcUrl;

        private Database(String name) {
            this.name = name;
        }

        public synchronized String getJdbcUrl() {
            if (jdbcUrl == null) {
                jdbcUrl = createDatabase(name);
            }
            return jdbcUrl;
        }

        public String getDatabaseName() {
            getJdbcUrl();
            return name;
        }

        public String getUsername() {
            return server().getUsername();
        }

        public String getPassword() {
            return server().getPassword();
        }
    }
}

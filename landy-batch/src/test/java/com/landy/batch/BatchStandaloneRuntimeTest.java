package com.landy.batch;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.File;
import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPairGenerator;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 배치 실행 진입점을 이 모듈의 운영 runtimeClasspath만으로 별도 JVM에서 prod 설정으로 기동한다.
 * API·관리자 모듈과 테스트 fixture·Mockito는 넣지 않고 DB 드라이버(H2)와 일회용 Firebase 키만 더한다.
 * 실행 인자는 배치 단독 실행이 기동에 요구하는 외부 설정 목록이며, 관리자 전용 callback 비밀키는 넣지 않는다.
 */
class BatchStandaloneRuntimeTest {

    private static final Duration STARTUP_TIMEOUT = Duration.ofSeconds(120);

    @TempDir
    private Path workDirectory;

    @Test
    void startsWithoutListeningOnTheConfiguredServerPort() throws Exception {
        int port;
        try (ServerSocket socket = new ServerSocket(0)) {
            port = socket.getLocalPort();
        }
        Path log = workDirectory.resolve("batch.log");
        Process process = start(port, log);
        try {
            awaitStarted(process, log);
            assertThat(listening(port))
                    .as("배치는 server.port를 받아도 HTTP 서버를 열지 않는다%n%s", output(log))
                    .isFalse();
        } finally {
            process.destroy();
            if (!process.waitFor(30, TimeUnit.SECONDS)) {
                process.destroyForcibly();
            }
        }
    }

    private Process start(int port, Path log) throws Exception {
        String productionClasspath = System.getProperty("landy.standalone.classpath");
        assertThat(productionClasspath)
                .as("Gradle이 배치 모듈의 운영 runtimeClasspath를 전달해야 한다")
                .isNotBlank()
                .doesNotContain("/classes/java/test", "/resources/test", "-test-fixtures");
        String h2 = Path.of(Class.forName("org.h2.Driver")
                        .getProtectionDomain()
                        .getCodeSource()
                        .getLocation()
                        .toURI())
                .toString();
        List<String> command = new ArrayList<>(List.of(
                Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-Xmx512m",
                "-cp",
                productionClasspath + File.pathSeparator + h2,
                BatchApplication.class.getName(),
                "--spring.profiles.active=prod",
                "--spring.datasource.url=jdbc:h2:mem:batch;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;"
                        + "DEFAULT_NULL_ORDERING=HIGH;NON_KEYWORDS=VALUE",
                "--spring.datasource.driver-class-name=org.h2.Driver",
                "--spring.datasource.username=sa",
                "--spring.datasource.password=",
                "--spring.flyway.enabled=false",
                "--spring.jpa.hibernate.ddl-auto=create-drop",
                "--server.address=127.0.0.1",
                "--server.port=" + port,
                "--firebase.service-account-path=" + firebaseServiceAccount().toUri(),
                "--jwt.key=standalone-runtime-test-jwt-signing-key-32bytes",
                "--oauth.apple.client-id=com.landy.test",
                "--oauth.apple.team-id=TESTTEAM",
                "--oauth.apple.key-id=TESTKEY",
                "--oauth.apple.private-key-base64=" + APPLE_TEST_PRIVATE_KEY,
                "--oauth.apple.token-encryption-key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
                "--contract-ocr.s3.bucket=landy-contract-ocr-test",
                "--contract-ocr.s3.kms-key-id=alias/landy-contract-ocr-test",
                // prod는 계약서 Slack 알림이 켜져 있어 webhook URL을 요구한다. 테스트는 외부 호출 없이 끈다.
                "--slack.contract.enabled=false"));
        ProcessBuilder builder = new ProcessBuilder(command)
                .directory(workDirectory.toFile())
                .redirectErrorStream(true)
                .redirectOutput(log.toFile());
        // 개발 머신·CI의 SPRING_*·DB_* 같은 환경변수와 AWS 자격증명이 기동 결과에 섞이지 않게 비운다.
        Map<String, String> environment = builder.environment();
        environment.clear();
        Path emptyAwsSettings = Files.createFile(workDirectory.resolve("aws-settings"));
        environment.put("AWS_ACCESS_KEY_ID", "standalone-test");
        environment.put("AWS_SECRET_ACCESS_KEY", "standalone-test");
        environment.put("AWS_EC2_METADATA_DISABLED", "true");
        environment.put("AWS_CONFIG_FILE", emptyAwsSettings.toString());
        environment.put("AWS_SHARED_CREDENTIALS_FILE", emptyAwsSettings.toString());
        return builder.start();
    }

    /** 외부 호출 없이 FirebaseApp을 초기화할 수 있는 일회용 서비스 계정 키를 만든다. */
    private Path firebaseServiceAccount() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        String privateKey = Base64.getEncoder()
                .encodeToString(generator.generateKeyPair().getPrivate().getEncoded());
        return Files.writeString(workDirectory.resolve("firebase-service-account.json"), """
            {"type": "service_account", "project_id": "landy-standalone-test", "private_key_id": "test",
             "private_key": "-----BEGIN PRIVATE KEY-----\\n%s\\n-----END PRIVATE KEY-----\\n",
             "client_email": "test@landy-standalone-test.iam.gserviceaccount.com", "client_id": "0"}
            """.formatted(privateKey));
    }

    private static void awaitStarted(Process process, Path log) throws Exception {
        long deadline = System.nanoTime() + STARTUP_TIMEOUT.toNanos();
        while (System.nanoTime() < deadline) {
            if (output(log).contains("Started BatchApplication in")) {
                return;
            }
            assertThat(process.isAlive()).as("배치 단독 기동 중 종료됐다%n%s", output(log)).isTrue();
            Thread.sleep(200);
        }
        throw new AssertionError("배치 단독 기동이 제한 시간 안에 끝나지 않았다\n" + output(log));
    }

    private static boolean listening(int port) {
        try (Socket ignored = new Socket("127.0.0.1", port)) {
            return true;
        } catch (IOException notListening) {
            return false;
        }
    }

    private static String output(Path log) throws IOException {
        return Files.exists(log) ? Files.readString(log, StandardCharsets.UTF_8) : "";
    }

    /** core·API 테스트 설정(landy-test.yml)과 같은 Apple 로그인 테스트 키(EC P-256 PKCS#8). */
    private static final String APPLE_TEST_PRIVATE_KEY =
            "MIGHAgEAMBMGByqGSM49AgEGCCqGSM49AwEHBG0wawIBAQQgJI4XUZPWbCaRjtVkIsfSnxizxUhciTuwmE6S3NVIWM6hRANCAAT39u6wN"
                    + "YdT1kmhpZNXCWRTcTM36FKL3fSrLX7+pi5KBT2FjjncUdbsrzOUyQngSUF2SIJw0nKSCKn3mVyzSnI2";
}

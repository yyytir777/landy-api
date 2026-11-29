package com.landy.admin;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.File;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPairGenerator;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 관리자 실행 진입점을 이 모듈의 운영 runtimeClasspath만으로 별도 JVM에서 prod 설정으로 기동한다.
 * API·배치·web 모듈과 테스트 fixture·Mockito는 넣지 않고 DB 드라이버(H2)와 일회용 Firebase 키만 더한다. core JAR는 Flyway SQL·
 * 공통 실행 설정·Logback 실행 리소스로만 classpath에 있고 빈·엔티티로 스캔되지 않는다({@link AdminApplicationBootTest}).
 * 실행 인자는 관리자 단독 실행이 기동에 요구하는 외부 설정 목록이다.
 */
class AdminStandaloneRuntimeTest {

    private static final Duration STARTUP_TIMEOUT = Duration.ofSeconds(120);

    private static final String CALLBACK_CLAIM =
            "/internal/v1/contract-ocr/tasks/00000000-0000-0000-0000-000000000000/claim";

    @TempDir
    private Path workDirectory;

    @Test
    void servesAdminHttpWithoutApiOrBatchModules() throws Exception {
        int port;
        try (ServerSocket socket = new ServerSocket(0)) {
            port = socket.getLocalPort();
        }
        Path log = workDirectory.resolve("admin.log");
        Process process = start(port, log);
        try {
            awaitStarted(process, log);
            assertThat(get(port, "/actuator/health")).as(output(log)).isEqualTo(200);
            HttpResponse<String> unauthenticated = send(port, "GET", "/v1/admin/users");
            assertThat(unauthenticated.statusCode()).as("관리자 API는 토큰 없이 401").isEqualTo(401);
            assertThat(unauthenticated.headers().firstValue("Content-Type")).hasValue("application/problem+json");
            assertThat(unauthenticated.body())
                    .contains("\"type\":\"/problems/access-token-missing\"")
                    .contains("\"instance\":\"/v1/admin/users\"");
            String traceId =
                    unauthenticated.headers().firstValue("X-Request-Id").orElseThrow();
            assertThat(UUID.fromString(traceId).toString()).isEqualTo(traceId);
            assertThat(get(port, "/v1/tenants")).as("사용자 API는 관리자 실행에 없다").isEqualTo(404);
            HttpResponse<String> unsignedCallback = send(port, "POST", CALLBACK_CLAIM);
            assertThat(unsignedCallback.statusCode())
                    .as("worker callback은 서명 없이 401")
                    .isEqualTo(401);
            assertThat(unsignedCallback.body()).contains("\"type\":\"/problems/contract-ocr-callback-unauthorized\"");
            assertThat(unsignedCallback.headers().firstValue("X-Request-Id")).isPresent();
            HttpResponse<String> wrongMethod = send(port, "PUT", "/v1/admin/users");
            assertThat(wrongMethod.statusCode()).isEqualTo(405);
            assertThat(wrongMethod.body())
                    .as("handler 없는 405도 사용자 API와 같은 problem이다")
                    .contains("\"type\":\"/problems/method-not-allowed\"")
                    .contains("\"instance\":\"/v1/admin/users\"");
            assertThat(send(port, "GET", "/v1/tenants").body()).contains("\"type\":\"/problems/not-found\"");
            // 관리자 실행에서는 관리자 접근 로그만 모든 경로를 맡으므로 요청마다 접근 로그가 한 줄이다.
            assertThat(countLines(log, "GET /v1/admin/users 401 ("))
                    .as(output(log))
                    .isEqualTo(1);
            assertThat(countLines(log, "PUT /v1/admin/users 405 ("))
                    .as(output(log))
                    .isEqualTo(1);
            assertThat(countLines(log, "GET /v1/tenants 404 (")).as(output(log)).isEqualTo(2);
            assertThat(countLines(log, "POST " + CALLBACK_CLAIM + " 401 ("))
                    .as(output(log))
                    .isEqualTo(1);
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
                .as("Gradle이 관리자 모듈의 운영 runtimeClasspath를 전달해야 한다")
                .isNotBlank()
                .doesNotContain("/classes/java/test", "/resources/test", "-test-fixtures");
        List<String> entries = List.of(productionClasspath.split(File.pathSeparator));
        assertThat(entries)
                .as("관리자 실행은 사용자 API HTTP 모듈(web)과 API·배치 실행 모듈 없이 뜬다")
                .noneMatch(entry -> Path.of(entry).getFileName().toString().matches("landy-(web|apis|batch)-.*"))
                .noneMatch(entry -> entry.contains("/modules/web/")
                        || entry.contains("/landy-apis/")
                        || entry.contains("/landy-batch/"));
        assertThat(entries)
                .as("core는 Flyway SQL·공통 실행 설정·Logback 실행 리소스로만 classpath에 있다")
                .anyMatch(entry -> Path.of(entry).getFileName().toString().matches("landy-core-.*\\.jar"));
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
                AdminApplication.class.getName(),
                "--spring.profiles.active=prod",
                "--spring.datasource.url=jdbc:h2:mem:admin;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;"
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
                "--slack.contract.enabled=false",
                // worker callback 검증은 관리자(선택 분석 모듈 포함)만 요구한다.
                "--contract-ocr.callback.secret=test-contract-ocr-callback-secret-32bytes"));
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
            if (output(log).contains("Started AdminApplication in")) {
                return;
            }
            assertThat(process.isAlive())
                    .as("관리자 단독 기동 중 종료됐다%n%s", output(log))
                    .isTrue();
            Thread.sleep(200);
        }
        throw new AssertionError("관리자 단독 기동이 제한 시간 안에 끝나지 않았다\n" + output(log));
    }

    private static int get(int port, String path) throws Exception {
        return send(port, "GET", path).statusCode();
    }

    private static HttpResponse<String> send(int port, String method, String path) throws Exception {
        try (HttpClient client = HttpClient.newHttpClient()) {
            HttpRequest request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                    .timeout(Duration.ofSeconds(10))
                    .method(method, HttpRequest.BodyPublishers.noBody())
                    .build();
            return client.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        }
    }

    /** 접근 로그는 응답을 쓴 뒤 남으므로 잠시 기다렸다가 같은 요청의 줄 수를 센다. */
    private static long countLines(Path log, String accessLog) throws Exception {
        Thread.sleep(500);
        return output(log).lines().filter(line -> line.contains(accessLog)).count();
    }

    private static String output(Path log) throws Exception {
        return Files.exists(log) ? Files.readString(log, StandardCharsets.UTF_8) : "";
    }

    /** core·API 테스트 설정(landy-test.yml)과 같은 Apple 로그인 테스트 키(EC P-256 PKCS#8). */
    private static final String APPLE_TEST_PRIVATE_KEY =
            "MIGHAgEAMBMGByqGSM49AgEGCCqGSM49AwEHBG0wawIBAQQgJI4XUZPWbCaRjtVkIsfSnxizxUhciTuwmE6S3NVIWM6hRANCAAT39u6wN"
                    + "YdT1kmhpZNXCWRTcTM36FKL3fSrLX7+pi5KBT2FjjncUdbsrzOUyQngSUF2SIJw0nKSCKn3mVyzSnI2";
}

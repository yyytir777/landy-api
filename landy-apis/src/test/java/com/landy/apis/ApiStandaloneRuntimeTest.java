package com.landy.apis;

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
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.jayway.jsonpath.JsonPath;

/**
 * API 실행 진입점을 통합 조립용 관리자·배치·선택 분석 JAR를 뺀 운영 runtimeClasspath로 별도 JVM에서 prod 설정으로 기동한다.
 * 테스트 fixture·Mockito는 넣지 않고 DB 드라이버(H2)와 일회용 Firebase 키만 더한다.
 * 실행 인자는 API 단독 실행이 기동에 요구하는 외부 설정 목록이며, 관리자 전용 callback 비밀키는 넣지 않는다.
 */
class ApiStandaloneRuntimeTest {

    private static final Duration STARTUP_TIMEOUT = Duration.ofSeconds(120);

    @TempDir
    private Path workDirectory;

    @Test
    void servesUserHttpWithoutAdminOrBatchModules() throws Exception {
        int port;
        try (ServerSocket socket = new ServerSocket(0)) {
            port = socket.getLocalPort();
        }
        Path log = workDirectory.resolve("api.log");
        Process process = start(port, log);
        try {
            awaitStarted(process, log);
            assertThat(get(port, "/actuator/health")).as(output(log)).isEqualTo(200);
            assertThat(get(port, "/v1/tenants")).as("사용자 API는 토큰 없이 401").isEqualTo(401);
            assertThat(get(port, "/v1/admin/users"))
                    .as("관리자 API는 API 단독 실행에 없다")
                    .isEqualTo(404);
            assertApiDocumentationUsesTrustedProxyProtocol(port);
        } finally {
            process.destroy();
            if (!process.waitFor(30, TimeUnit.SECONDS)) {
                process.destroyForcibly();
            }
        }
    }

    /** 실제 prod Tomcat이 Nginx의 HTTPS만 승계하고 임의 forwarded host·port는 문서 URL에 쓰지 않는지 확인한다. */
    private static void assertApiDocumentationUsesTrustedProxyProtocol(int port) throws Exception {
        try (HttpClient client = HttpClient.newHttpClient()) {
            HttpResponse<String> specification =
                    client.send(proxyRequest(port, "/v3/api-docs"), HttpResponse.BodyHandlers.ofString());
            assertThat(specification.statusCode()).isEqualTo(200);
            assertThat(JsonPath.<String>read(specification.body(), "$.servers[0].url"))
                    .isEqualTo("https://127.0.0.1");
            assertThat(JsonPath.<Map<String, Object>>read(specification.body(), "$.paths"))
                    .containsKey("/v1/tenants");

            HttpResponse<String> scalar =
                    client.send(proxyRequest(port, "/scalar"), HttpResponse.BodyHandlers.ofString());
            assertThat(scalar.statusCode()).isEqualTo(200);
            assertThat(scalar.body())
                    .contains("https://127.0.0.1/v3/api-docs")
                    .doesNotContain("attacker.example", ":444");

            // Scalar는 요청별 URL을 만들며 이전 HTTPS 요청의 값을 singleton 설정에 남기지 않는다.
            HttpRequest directRequest = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/scalar"))
                    .timeout(Duration.ofSeconds(10))
                    .build();
            HttpResponse<String> directScalar = client.send(directRequest, HttpResponse.BodyHandlers.ofString());
            assertThat(directScalar.statusCode()).isEqualTo(200);
            assertThat(directScalar.body()).contains("http://127.0.0.1:" + port + "/v3/api-docs");
        }
    }

    /** Nginx가 넘긴 HTTPS와 함께 클라이언트가 주장한 host·port를 넣어 원본 URL의 신뢰 경계를 검증한다. */
    private static HttpRequest proxyRequest(int port, String path) {
        return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .timeout(Duration.ofSeconds(10))
                .header("X-Forwarded-Proto", "https")
                .header("X-Forwarded-For", "203.0.113.10")
                .header("X-Forwarded-Host", "attacker.example")
                .header("X-Forwarded-Port", "444")
                .header("Forwarded", "proto=http;host=attacker.example:444;for=203.0.113.10")
                .build();
    }

    private Process start(int port, Path log) throws Exception {
        String productionClasspath = System.getProperty("landy.standalone.classpath");
        assertThat(productionClasspath)
                .as("Gradle이 관리자·배치를 뺀 API 운영 runtimeClasspath를 전달해야 한다")
                .isNotBlank()
                .doesNotContain("/classes/java/test", "/resources/test", "-test-fixtures");
        assertThat(productionClasspath.split(File.pathSeparator))
                .as("통합 조립용 관리자·배치·선택 분석 JAR는 API 단독 실행에 넣지 않는다")
                .noneMatch(entry ->
                        Path.of(entry).getFileName().toString().matches("landy-(admin|batch|contract-ocr)-.*"));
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
                Application.class.getName(),
                "--spring.profiles.active=prod",
                "--spring.datasource.url=jdbc:h2:mem:api;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;"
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
            if (output(log).contains("Started Application in")) {
                return;
            }
            assertThat(process.isAlive())
                    .as("API 단독 기동 중 종료됐다%n%s", output(log))
                    .isTrue();
            Thread.sleep(200);
        }
        throw new AssertionError("API 단독 기동이 제한 시간 안에 끝나지 않았다\n" + output(log));
    }

    private static int get(int port, String path) throws Exception {
        try (HttpClient client = HttpClient.newHttpClient()) {
            HttpRequest request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                    .timeout(Duration.ofSeconds(10))
                    .build();
            return client.send(request, HttpResponse.BodyHandlers.discarding()).statusCode();
        }
    }

    private static String output(Path log) throws Exception {
        return Files.exists(log) ? Files.readString(log, StandardCharsets.UTF_8) : "";
    }

    /** core·API 테스트 설정(landy-test.yml)과 같은 Apple 로그인 테스트 키(EC P-256 PKCS#8). */
    private static final String APPLE_TEST_PRIVATE_KEY =
            "MIGHAgEAMBMGByqGSM49AgEGCCqGSM49AwEHBG0wawIBAQQgJI4XUZPWbCaRjtVkIsfSnxizxUhciTuwmE6S3NVIWM6hRANCAAT39u6wN"
                    + "YdT1kmhpZNXCWRTcTM36FKL3fSrLX7+pi5KBT2FjjncUdbsrzOUyQngSUF2SIJw0nKSCKn3mVyzSnI2";
}

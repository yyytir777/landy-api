import org.springframework.boot.gradle.tasks.run.BootRun

plugins {
    java
    alias(libs.plugins.spring.dependency.management)
    alias(libs.plugins.spotless)
    alias(libs.plugins.spring.boot)
    alias(libs.plugins.sentry)
}

dependencies {
    // core는 실행 리소스(Flyway SQL, landy-runtime.yml·프로파일 yml, logback-spring.xml)만 제공한다.
    // AdminApplication은 관리자·contract-ocr 패키지만 스캔하므로 core 클래스는 빈·엔티티로 쓰이지 않고 컴파일 경로에도 없다.
    runtimeOnly(project(":core"))

    implementation(project(":contract-ocr"))

    implementation(libs.spring.boot.starter.validation)
    implementation(libs.spring.boot.starter.webmvc)
    // 관리자 소유 엔티티·Repository와 JPA·JDBC 자동 구성. core 없이 단독 실행할 때도 같은 구성을 쓴다.
    implementation(libs.spring.boot.starter.data.jpa)
    // 관리자 API 문서 표시(@Operation·@Parameter)와 worker callback 서명 헤더의 OpenAPI 보안 정의.
    implementation(libs.springdoc.common)
    // HTTP 응답·저장 JSON은 Boot가 구성한 Jackson 3 매퍼로 쓰고, 일부 응답 필드 표시는 Jackson 어노테이션으로 정한다.
    implementation(libs.jackson3.databind)
    implementation(libs.jackson.annotations)
    // Apple 토큰 철회 HTTP 호출을 사용자 경로와 같은 관측(Observation) 이름으로 남긴다.
    implementation(libs.micrometer.observation)
    // 관리자 전용 외부 연동: 원본 열람 URL 서명(S3), FCM 즉시 발송·topic 관리, 승인 알림톡 템플릿 조회·발송.
    implementation(platform(libs.aws.bom))
    implementation(libs.aws.s3)
    implementation(libs.firebase.admin)
    implementation(libs.solapi.sdk)
    // 관리자 토큰 검증과 대리 로그인 토큰 발급. 사용자 API와 같은 jwt.* 키·토큰 형식을 쓴다.
    implementation(libs.jjwt.api)
    // 관리자가 사용자 대신 수행한 임차인 등록·삭제의 contract_added 수집과 세입자 수 동기화. 사용자 API와 같은 posthog.* 키를 쓴다.
    implementation(libs.posthog)
    runtimeOnly(libs.jjwt.impl)
    runtimeOnly(libs.jjwt.jackson)
    runtimeOnly(libs.spring.boot.starter.flyway)
    runtimeOnly(libs.flyway.postgresql)
    runtimeOnly(libs.spring.boot.starter.actuator)
    runtimeOnly(libs.postgresql.driver)
    runtimeOnly(libs.micrometer.prometheus)
    runtimeOnly(libs.hibernate.micrometer)
    // 관리자 저장소의 PostgreSQL 쿼리와 실제 Batch 메타데이터 저장 형식을 함께 검증한다.
    testImplementation(libs.spring.boot.starter.batch.jdbc.test)
    testImplementation(libs.spring.boot.starter.data.jpa.test)
    testImplementation(libs.spring.boot.starter.webmvc.test)
    testImplementation(libs.flyway.core)
    testImplementation(platform(libs.testcontainers.bom))
    testImplementation(libs.testcontainers.junit)
    testImplementation(libs.testcontainers.postgresql)
    testRuntimeOnly(libs.h2)
}

// core 데이터 계약 검증: 관리자가 쓴 데이터를 사용자 경로(core)가 읽는지, 저장 형식·어휘가 같은지만 core와 대조한다.
// 분리가 끝나면 운영 코드와 일반 test는 core 로직에 기대지 않고, core·usecases·core fixture 의존은 이 suite에만 남는다.
testing {
    suites {
        register<JvmTestSuite>("coreContractTest") {
            // importedProperties는 Boot의 원래 값이므로 공통 BOM 속성과 같은 카탈로그 버전을 사용한다.
            useJUnitJupiter(
                libs.versions.junit.jupiter
                    .get(),
            )
            dependencies {
                implementation(project())
                implementation(project(":core"))
                implementation(testFixtures(project(":core")))
                implementation(project(":usecases"))
                // 관리자 탈퇴가 쓰는 contract-ocr 계약서 정리의 결과·신호를 사용자 탈퇴와 대조한다.
                implementation(project(":contract-ocr"))
                // 같은 테이블 매핑 정의(@Column 등)를 core와 대조한다.
                implementation(libs.jakarta.persistence.api)
                // 관리자·사용자 API가 서로의 토큰을 받는지, claim 일부만 바꾼 토큰을 직접 서명해 판정을 대조한다.
                implementation(libs.jjwt.api)
                // 관리자 탈퇴·대리 로그인, 관리자가 쓴 임대·집수리 데이터와 알림·알림톡 행을 사용자 경로가 그대로 읽고 보내는지
                // Flyway로 만든 실제 PostgreSQL 스키마와 통합 H2 컨텍스트로 대조한다. 저장 payload는 같은 Boot ObjectMapper 바이트로
                // 비교하고, 두 Firebase 앱이 함께 뜨는지도 확인한다.
                implementation(libs.spring.boot.starter.data.jpa.test)
                implementation(libs.spring.boot.starter.webmvc.test)
                implementation(libs.jackson3.databind)
                implementation(libs.firebase.admin)
                implementation(platform(libs.testcontainers.bom))
                implementation(libs.testcontainers.junit)
                runtimeOnly(libs.h2)
                runtimeOnly(libs.junit.platform.launcher)
            }
            targets.configureEach { testTask.configure { shouldRunAfter(tasks.named("test")) } }
        }
    }
}
tasks.named("check") { dependsOn(testing.suites.named("coreContractTest")) }

// lombok.config는 생성 코드(생성자 @Qualifier 복사)를 바꾸므로 컴파일 입력으로 둔다.
tasks.withType<JavaCompile>().configureEach {
    inputs.file("lombok.config").withPathSensitivity(PathSensitivity.RELATIVE).withPropertyName("lombokConfig")
}

springBoot { mainClass.set("com.landy.admin.AdminApplication") }

sentry {
    autoInstallation {
        sentryVersion.set(
            libs.versions.sentry.sdk
                .get(),
        )
    }
}

// API의 runtimeOnly에는 실행 JAR이 아닌 일반 라이브러리 variant가 들어간다.
tasks.named<Jar>("jar") { archiveClassifier.set("plain") }
tasks.named<BootRun>("bootRun") { workingDir(rootProject.projectDir) }
tasks.named<Test>("test") {
    // 독립 기동 테스트는 이 모듈의 운영 runtimeClasspath만으로 실제 main을 별도 JVM에서 실행한다.
    val standaloneClasspath = sourceSets.main.get().runtimeClasspath
    inputs
        .files(standaloneClasspath)
        .withNormalizer(ClasspathNormalizer::class.java)
        .withPropertyName("standaloneClasspath")
    jvmArgumentProviders.add(
        CommandLineArgumentProvider { listOf("-Dlandy.standalone.classpath=${standaloneClasspath.asPath}") },
    )
    // 배치와 같은 값을 유지해야 하는 parity 테스트가 의존 없이 배치의 소스·계약 파일을 직접 읽는다.
    val batchSources = rootProject.file("landy-batch/src")
    inputs
        .files(
            batchSources.resolve("test/resources/batch-operations-contract.tsv"),
            batchSources.resolve(
                "main/java/com/landy/batch/notification/implementation/device/SilentWakeupSender.java",
            ),
            batchSources.resolve("main/java/com/landy/batch/notification/infra/batch/fcm/SilentWakeupFcmClient.java"),
        ).withPathSensitivity(PathSensitivity.RELATIVE)
        .withPropertyName("batchParitySources")
    // 공용 오류에서 복제한 관리자·계약서 OCR 오류의 parity 테스트가 web 의존 없이 공용 오류 계약 파일을 직접 읽는다.
    inputs
        .file(rootProject.file("modules/web/src/test/resources/error-code-http-contract.tsv"))
        .withPathSensitivity(PathSensitivity.RELATIVE)
        .withPropertyName("sharedErrorContract")
}

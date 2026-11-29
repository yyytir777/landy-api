plugins {
    java
    alias(libs.plugins.spring.dependency.management)
    alias(libs.plugins.spotless)
}

dependencies {
    // 통합 테스트는 core의 Flyway SQL과 공통 실행 설정(landy-runtime.yml)만 실행 리소스로 읽는다. core 클래스는 참조하지 않는다.
    testRuntimeOnly(project(":core"))

    implementation(libs.spring.boot.starter.data.jpa)
    // HTTP 서버 없이도 저장 JSON·Lambda payload용 ObjectMapper를 Boot가 구성한다.
    implementation(libs.spring.boot.starter.jackson)
    // 계약서 초안 JSON(S3 draft·관리자 확정값)의 Bean Validation.
    implementation(libs.spring.boot.starter.validation)
    // 계약서 S3 객체의 검증·보존 태깅·삭제·draft 읽기·쓰기와 선택 분석 Lambda 호출.
    implementation(platform(libs.aws.bom))
    implementation(libs.aws.s3)
    implementation(libs.aws.lambda)
    implementation(libs.aws.url.connection.client)
    // 멱등·접수·storage 적체·이전 worker 지표와 운영 Slack 알림.
    implementation(libs.micrometer.core)
    implementation(libs.spring.web)
    testImplementation(libs.spring.boot.starter.data.jpa.test)
    testImplementation(libs.spring.boot.starter.restclient.test)
    testImplementation(platform(libs.testcontainers.bom))
    testImplementation(libs.testcontainers.junit)
    testImplementation(libs.testcontainers.postgresql)
    testRuntimeOnly(libs.postgresql.driver)
    testRuntimeOnly(libs.spring.boot.starter.flyway)
    testRuntimeOnly(libs.flyway.postgresql)
}

// core 데이터 계약 검증: contract-ocr가 쓴 데이터를 사용자 경로(core)가 읽는지, 저장 형식·어휘가 같은지만 core와 대조한다.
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
                // 같은 테이블 매핑 정의(@Column 등)를 core와 대조하고, 두 모듈의 엔티티·Repository를 한 영속성 단위에서 함께 쓴다.
                implementation(libs.jakarta.persistence.api)
                implementation(libs.spring.boot.starter.data.jpa.test)
                // 저장 JSON의 바이트 대조는 운영과 같은 Boot ObjectMapper로, draft 대조는 같은 Bean Validation으로 한다.
                implementation(libs.spring.boot.starter.jackson)
                implementation(libs.spring.boot.starter.validation)
                // draft 읽기·쓰기 대조에서 두 모듈의 S3 어댑터에 같은 mock client를 넣는다.
                implementation(platform(libs.aws.bom))
                implementation(libs.aws.s3)
                // 두 모듈의 지표가 같은 이름·tag로 등록되는지 대조한다.
                implementation(libs.micrometer.core)
                // 두 모듈이 같은 행을 번갈아 처리하는 계약은 운영과 같은 PostgreSQL 스키마(Flyway, ddl validate)에서 확인한다.
                implementation(platform(libs.testcontainers.bom))
                implementation(libs.testcontainers.junit)
                // 통지 억제 컬럼의 추가 전후 스키마·기본값을 실제 Flyway 업그레이드로 검증한다.
                implementation(libs.flyway.core)
                runtimeOnly(libs.postgresql.driver)
                runtimeOnly(libs.spring.boot.starter.flyway)
                runtimeOnly(libs.flyway.postgresql)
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

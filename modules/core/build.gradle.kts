plugins {
    java
    // src/testFixtures/java의 Fixture·테스트 지원 코드를 별도 JAR로 만들어 다른 모듈의 테스트에서 재사용한다.
    `java-test-fixtures`
    alias(libs.plugins.spring.dependency.management)
    alias(libs.plugins.spotless)
}

dependencies {
    implementation(project(":usecases"))
    testFixturesImplementation(project(":usecases"))

    implementation(libs.spring.boot.starter.validation)
    implementation(libs.spring.boot.starter.data.jpa)
    implementation(libs.hibernate.spatial)
    implementation(libs.jts.core)
    // OAuth·Apple HTTP 인터페이스와 RestClient 자동 구성을 서버 모듈에 기대지 않고 소유한다.
    implementation(libs.spring.boot.starter.restclient)
    // JSON 저장·외부 연동에 쓰는 ObjectMapper 빈은 web 모듈 없이도 구성되어야 한다.
    implementation(libs.spring.boot.starter.jackson)
    implementation(libs.jackson2.databind)
    implementation(libs.micrometer.core)
    implementation(platform(libs.aws.bom))
    implementation(libs.aws.s3)
    implementation(libs.aws.url.connection.client)
    implementation(libs.firebase.admin)
    implementation(libs.solapi.sdk)
    implementation(libs.posthog)
    implementation(libs.jjwt.api)
    implementation(libs.pdfbox)
    runtimeOnly(libs.jjwt.impl)
    runtimeOnly(libs.jjwt.jackson)
    testImplementation(libs.spring.boot.starter.data.jpa.test)
    testImplementation(libs.spring.boot.starter.restclient.test)
    testImplementation(libs.spring.boot.micrometer.metrics)
    testImplementation(libs.micrometer.prometheus)
    testImplementation(platform(libs.testcontainers.bom))
    testImplementation(libs.testcontainers.junit)
    testImplementation(libs.flyway.core)
    testFixturesImplementation(libs.spring.jdbc)
    testFixturesImplementation(libs.spring.data.jpa)
    testFixturesImplementation(libs.jakarta.persistence.api)
    testFixturesImplementation(libs.spring.boot.starter.test)
    testFixturesImplementation(libs.firebase.admin)
    testFixturesImplementation(libs.flyway.core)
    // SharedPostgres가 테스트 JVM마다 PostgreSQL 서버 하나를 띄운다.
    testFixturesImplementation(platform(libs.testcontainers.bom))
    testFixturesImplementation(libs.testcontainers.postgresql)
    testRuntimeOnly(libs.h2)
    testRuntimeOnly(libs.postgresql.driver)
    testRuntimeOnly(libs.spring.boot.starter.flyway)
    testRuntimeOnly(libs.flyway.postgresql)
}

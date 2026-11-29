import org.springframework.boot.gradle.tasks.run.BootRun

plugins {
    java
    alias(libs.plugins.spring.dependency.management)
    alias(libs.plugins.spotless)
    alias(libs.plugins.spring.boot)
    alias(libs.plugins.sentry)
}

dependencies {
    // 외부 연동 실패를 공통 오류 계약(BusinessException·ErrorCode)으로 알린다.
    implementation(project(":usecases"))
    implementation(project(":core"))
    testImplementation(testFixtures(project(":core")))

    implementation(libs.jakarta.persistence.api)
    implementation(libs.spring.data.jpa)
    implementation(libs.hibernate.core)
    implementation(libs.spring.boot.starter.batch.jdbc)
    // BatchActivityEndpoint의 @Endpoint/@ReadOperation과 독립 실행 시 관측 구성에 사용한다.
    implementation(libs.spring.boot.starter.actuator)
    // 배치 전용 외부 연동: 사일런트 푸시 topic 발송(FCM), 만료 집수리 사진의 버전 삭제(S3).
    implementation(libs.firebase.admin)
    implementation(platform(libs.aws.bom))
    implementation(libs.aws.s3)
    implementation(libs.aws.url.connection.client)
    runtimeOnly(libs.spring.boot.starter.flyway)
    runtimeOnly(libs.flyway.postgresql)
    runtimeOnly(libs.postgresql.driver)
    runtimeOnly(libs.micrometer.prometheus)
    runtimeOnly(libs.hibernate.micrometer)
    testImplementation(libs.spring.boot.starter.batch.jdbc.test)
    testImplementation(libs.spring.boot.starter.data.jpa.test)
    testImplementation(libs.jackson3.databind)
    testImplementation(libs.flyway.core)
    testImplementation(platform(libs.testcontainers.bom))
    testImplementation(libs.testcontainers.junit)
    testRuntimeOnly(libs.h2)
}

springBoot { mainClass.set("com.landy.batch.BatchApplication") }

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
}

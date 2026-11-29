import org.springframework.boot.gradle.tasks.run.BootRun

plugins {
    java
    alias(libs.plugins.spring.dependency.management)
    alias(libs.plugins.spotless)
    alias(libs.plugins.spring.boot)
    alias(libs.plugins.sentry)
}

dependencies {
    // API 단독 실행에 필요한 UseCase 구현·공통 런타임 설정·Flyway SQL. 컴파일 경로는 넓히지 않는다.
    runtimeOnly(project(":core"))
    // 지금은 API·관리자·배치를 하나의 실행 JAR와 JVM에서 함께 실행한다.
    // 추후 관리자·배치를 독립 배포할 때는 아래의 runtimeOnly 선언을 제거하고 각 모듈의 실행 JAR를 사용한다.
    runtimeOnly(project(":landy-admin"))
    runtimeOnly(project(":landy-batch"))

    implementation(project(":usecases"))
    implementation(project(":web"))

    implementation(libs.spring.boot.starter.validation)
    implementation(libs.spring.boot.starter.webmvc)
    implementation(libs.jackson.annotations)
    implementation(libs.jackson3.databind)
    implementation(libs.springdoc.common)
    // 실행 DB·마이그레이션·관측 구성은 실행 모듈이 조립한다.
    runtimeOnly(libs.spring.boot.starter.flyway)
    runtimeOnly(libs.flyway.postgresql)
    runtimeOnly(libs.spring.boot.starter.actuator)
    runtimeOnly(libs.postgresql.driver)
    runtimeOnly(libs.micrometer.prometheus)
    runtimeOnly(libs.hibernate.micrometer)
    // 실행 조립 검증에서는 외부 Firebase 인증 없이 SDK 빈을 대체한다.
    testImplementation(libs.firebase.admin)
    testImplementation(libs.archunit.junit6)
    testImplementation(libs.spring.boot.starter.webmvc.test)
    testRuntimeOnly(libs.h2)
}

springBoot { mainClass.set("com.landy.apis.Application") }

sentry {
    autoInstallation {
        sentryVersion.set(
            libs.versions.sentry.sdk
                .get(),
        )
    }
}

tasks.named<Jar>("jar") { enabled = false }
tasks.named<BootRun>("bootRun") { workingDir(rootProject.projectDir) }
tasks.withType<Test>().configureEach {
    // 구조 테스트는 bytecode뿐 아니라 실제 소스의 모듈 소유권도 읽는다.
    inputs
        .files(rootProject.subprojects.map { it.fileTree("src/main/java") })
        .withPathSensitivity(PathSensitivity.RELATIVE)
}
tasks.named<Test>("test") {
    // 독립 기동 테스트는 통합 조립용 관리자·배치·선택 분석 JAR를 뺀 운영 runtimeClasspath로 실제 main을 실행한다.
    val bundledModules = setOf(":landy-admin", ":landy-batch", ":contract-ocr")
    val standaloneLibraries =
        configurations.runtimeClasspath
            .get()
            .incoming
            .artifactView {
                componentFilter { it !is ProjectComponentIdentifier || it.projectPath !in bundledModules }
            }.files
    val standaloneClasspath = sourceSets.main.get().output + standaloneLibraries
    inputs
        .files(standaloneClasspath)
        .withNormalizer(ClasspathNormalizer::class.java)
        .withPropertyName("standaloneClasspath")
    jvmArgumentProviders.add(
        CommandLineArgumentProvider { listOf("-Dlandy.standalone.classpath=${standaloneClasspath.asPath}") },
    )
}

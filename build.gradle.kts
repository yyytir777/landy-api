import com.diffplug.gradle.spotless.SpotlessExtension
import io.spring.gradle.dependencymanagement.dsl.DependencyManagementExtension

plugins {
    base
    alias(libs.plugins.spotless)
    alias(libs.plugins.spring.dependency.management) apply false
    alias(libs.plugins.spring.boot) apply false
    alias(libs.plugins.sentry) apply false
}

// 하위 프로젝트의 카탈로그 extension이 등록되기 전에 공통 속성을 설정하므로 루트에서 값을 먼저 읽는다.
val upgradedBomVersions =
    mapOf(
        "jackson-bom.version" to libs.versions.jackson.get(),
        "jackson-2-bom.version" to libs.versions.jackson2.get(),
        "hibernate.version" to libs.versions.hibernate.get(),
        "flyway.version" to libs.versions.flyway.get(),
        "junit-jupiter.version" to
            libs.versions.junit.jupiter
                .get(),
        "mockito.version" to libs.versions.mockito.get(),
        "lombok.version" to libs.versions.lombok.get(),
        "slf4j.version" to libs.versions.slf4j.get(),
        "h2.version" to libs.versions.h2.get(),
        "tomcat.version" to libs.versions.tomcat.get(),
        "logback.version" to libs.versions.logback.get(),
        "log4j2.version" to libs.versions.log4j2.get(),
        "byte-buddy.version" to
            libs.versions.byte.buddy
                .get(),
        "hibernate-validator.version" to
            libs.versions.validation.engine
                .get(),
    )

repositories { mavenCentral() }

// 모듈은 plugins 블록에서 플러그인을 직접 선택하고, 공통 설정만 여기서 공유한다.
subprojects {
    group = "landy"
    version = "0.0.1-SNAPSHOT"
    repositories { mavenCentral() }

    // Boot 플러그인의 자동 BOM import와 라이브러리 모듈의 명시 import에 같은 버전 속성을 적용한다.
    // import 한 곳의 bomProperty만 바꾸면 실행 모듈의 자동 import가 기본 버전을 다시 적용한다.
    upgradedBomVersions.forEach { (property, version) -> extra[property] = version }

    plugins.withId("java") {
        extensions.configure<BasePluginExtension> {
            archivesName.set("landy-${project.name.removePrefix("landy-")}")
        }
        extensions.configure<JavaPluginExtension> {
            toolchain {
                languageVersion =
                    JavaLanguageVersion.of(
                        libs.versions.java
                            .get()
                            .toInt(),
                    )
            }
        }
        tasks.withType<JavaCompile>().configureEach {
            options.encoding = "UTF-8"
            options.compilerArgs.add("-parameters")
        }

        val mockitoAgent = configurations.create("mockitoAgent")
        dependencies {
            add("compileOnly", libs.lombok)
            add("annotationProcessor", libs.lombok)
            add("testCompileOnly", libs.lombok)
            add("testAnnotationProcessor", libs.lombok)
            add("testRuntimeOnly", libs.junit.platform.launcher)
            val mockitoAgentDependency =
                add(
                    "mockitoAgent",
                    libs.mockito.core.get(),
                ) as ExternalModuleDependency
            mockitoAgentDependency.isTransitive = false
        }
        tasks.withType<Test>().configureEach {
            useJUnitPlatform()
            maxHeapSize = "1g"
            // 로컬은 프로젝트 병렬 실행을 기본으로 끈다. CI는 worker 2개·모듈당 fork 1개로 제한한다.
            maxParallelForks = providers.gradleProperty("testForks").orNull?.toInt()?.also {
                require(it in 1..4) { "testForks must be between 1 and 4" }
            } ?: (Runtime.getRuntime().availableProcessors() / 2).coerceIn(1, 4)
            // Docker가 없는 환경에서 건너뛴 결과 등을 배포 검증에 재사용하지 않는다.
            outputs.doNotCacheIf("테스트는 Docker 가용성 등 외부 상태를 검증한다") { true }
            inputs.file(rootProject.file(".github/workflows/deploy.yml")).withPathSensitivity(PathSensitivity.RELATIVE)
            systemProperty("landy.repoRoot", rootProject.projectDir.absolutePath)
            jvmArgs("-javaagent:${mockitoAgent.asPath}", "-Xshare:off")
        }
    }

    plugins.withId("io.spring.dependency-management") {
        extensions.configure<DependencyManagementExtension> {
            imports {
                mavenBom(
                    libs.spring.boot.bom
                        .get()
                        .toString(),
                )
            }
        }
    }
    plugins.withId("com.diffplug.spotless") {
        extensions.configure<SpotlessExtension> {
            encoding("UTF-8")
            java {
                target("src/**/*.java")
                targetExclude("**/generated/**", "**/build/**")
                forbidWildcardImports()
                removeUnusedImports()
                palantirJavaFormat(
                    libs.versions.palantir.java.format
                        .get(),
                )
                formatAnnotations()
                importOrder("\\#", "java", "javax", "jakarta", "org", "com", "", "com.landy")
                trimTrailingWhitespace()
                endWithNewline()
            }
        }
    }
}

// Gradle Kotlin DSL도 루트 포맷 명령으로 함께 정리한다.
spotless {
    kotlinGradle {
        target(
            "*.gradle.kts",
            "*/build.gradle.kts",
            "modules/*/build.gradle.kts",
        )
        ktlint(libs.versions.ktlint.get())
        trimTrailingWhitespace()
        endWithNewline()
    }
}

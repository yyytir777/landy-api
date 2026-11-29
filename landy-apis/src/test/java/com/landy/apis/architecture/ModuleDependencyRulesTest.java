package com.landy.apis.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.AnnotatedGenericBeanDefinition;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.context.annotation.AnnotationBeanNameGenerator;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.stereotype.Component;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.Dependency;
import com.tngtech.archunit.core.domain.JavaAnnotation;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.domain.JavaCodeUnit;
import com.tngtech.archunit.core.domain.JavaField;
import com.tngtech.archunit.core.domain.JavaMethod;
import com.tngtech.archunit.core.domain.JavaModifier;
import com.tngtech.archunit.core.domain.JavaParameter;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;

/**
 * split package를 허용하면서 실제 소스 파일의 모듈 소유권으로 컴파일된 클래스 의존성을 검사한다.
 *
 * <p>landy-apis 통합 테스트의 전체 production classpath를 읽는다. 소스와 가져온 클래스 집합을 먼저 대조하므로 일부 모듈이
 * classpath에서 빠져 빈 검사로 통과할 수 없다. 중첩·익명 클래스는 바깥 소스 파일의 모듈을 따른다.
 *
 * <p>core·usecases·web은 API의 직접 의존으로, admin·batch·contract-ocr는 현재 통합 조립({@code runtimeOnly})으로 들어온다.
 * 공유 모듈 자체를 보는 규칙(이름·라이브러리·패키지 참조)은 그 모듈의 bytecode만 읽는다. 호출자가 사용자 경로 밖에만 있는지,
 * core 저장소 메서드에 호출자가 있는지 판정하는 규칙은 실행 모듈의 bytecode가 필요하므로, 통합 조립을 없앨 때는 이 테스트의 class
 * 입력을 함께 옮긴다.
 *
 * <p>landy-admin·contract-ocr는 core와 데이터 모델(스키마·저장 값·잠금 규약·저장 형식)만 공유하고 core·usecases·web 코드를
 * 참조하지 않는다. bytecode 의존으로 잡히지 않는 문자열 결합(JPQL FQN, 빈 이름 qualifier, 기본 후보 빈, Spring Data auditing,
 * 엔티티 이름)도 따로 막는다.
 */
@DisplayName("Gradle 모듈의 production 클래스 경계")
class ModuleDependencyRulesTest {

    private static final List<String> MODULES =
            List.of("landy-apis", "landy-admin", "landy-batch", "core", "contract-ocr", "web", "usecases");

    private static final String APPLICATION_ENTRYPOINT = "com.landy.apis.Application";

    private static final Map<String, String> EXECUTION_BOOTSTRAPS = Map.of(
            APPLICATION_ENTRYPOINT,
            "landy-apis",
            "com.landy.admin.AdminApplication",
            "landy-admin",
            "com.landy.batch.BatchApplication",
            "landy-batch");

    // runtimeOnly 조립은 클래스 참조를 허용하지 않는다. API의 실제 bytecode 의존은 공개 계약과 web으로 제한한다.
    // 관리자·contract-ocr는 core와 데이터 모델만 공유하므로 core·usecases·web을 참조하지 않는다.
    private static final Map<String, Set<String>> ALLOWED_DEPENDENCIES = Map.of(
            "landy-apis", Set.of("usecases", "web"),
            "landy-admin", Set.of("contract-ocr"),
            "landy-batch", Set.of("core", "usecases"),
            "web", Set.of("usecases"),
            "contract-ocr", Set.of(),
            "core", Set.of("usecases"),
            "usecases", Set.of());

    // core에는 사용자 경로(landy-apis → usecases → core)가 쓰는 코드만 둔다. core를 재사용하는 실행 모듈 중 사용자 경로가 아닌 것은
    // 배치뿐이다(관리자·contract-ocr는 core를 참조하지 않는다). 배치만 쓰는 코드는 배치에 둔다.
    private static final Set<String> NON_USER_PATH_MODULES = Set.of("landy-batch");

    /** core와 데이터 모델만 공유하는 모듈이다. 자기 패키지 밖의 Landy 코드에 문자열로도 기대지 않는다. */
    private static final Map<String, List<String>> DATA_MODEL_ONLY_MODULES = Map.of(
            "landy-admin", List.of("com.landy.admin", "com.landy.contractocr"),
            "contract-ocr", List.of("com.landy.contractocr"));

    /** 어노테이션 문자열 안의 Landy 패키지·타입 이름이다(예: JPQL의 enum 상수 FQN, 조건부 클래스 이름). */
    private static final Pattern LANDY_NAME = Pattern.compile("com\\.landy\\.[A-Za-z_][\\w.$]*");

    /** 관리자·contract-ocr가 빈 이름으로 주입받아도 되는 Boot 소유 빈이다. 나머지 qualifier는 자기 접두 빈만 가리킨다. */
    private static final Set<String> ALLOWED_FOREIGN_QUALIFIERS = Set.of("applicationTaskExecutor");

    private static final List<String> OWN_BEAN_NAME_PREFIXES = List.of("admin", "contractOcr");

    /**
     * 통합 실행에서 core·web·Boot가 같은 타입으로 주입받거나 Boot 자동 구성이 {@code @ConditionalOnMissingBean}으로 확인하는 타입이다.
     * 관리자·contract-ocr가 이 타입을 기본 후보 빈으로 만들면 주입이 모호해지거나 사용자 API의 자동 구성이 조용히 꺼진다.
     */
    private static final List<String> SHARED_BEAN_TYPES = List.of(
            "java.time.Clock",
            "java.util.concurrent.Executor",
            "software.amazon.awssdk.services.s3.S3Client",
            "software.amazon.awssdk.services.s3.presigner.S3Presigner",
            "software.amazon.awssdk.auth.credentials.AwsCredentialsProvider",
            "com.google.firebase.FirebaseApp",
            "com.google.firebase.messaging.FirebaseMessaging",
            "org.springframework.web.client.RestClient",
            "org.springframework.web.client.RestClient$Builder",
            "com.solapi.sdk.message.service.DefaultMessageService",
            "tools.jackson.databind.ObjectMapper",
            "com.fasterxml.jackson.databind.ObjectMapper",
            "org.springframework.data.auditing.DateTimeProvider",
            "io.swagger.v3.oas.models.OpenAPI",
            "org.springframework.data.web.config.PageableHandlerMethodArgumentResolverCustomizer",
            // 사용자 경로와 관리자 모두 구현 클래스(PostHog)가 아니라 이 인터페이스로 빈을 선언·주입한다. 판정은 isAssignableFrom이라
            // 인터페이스를 적어야 인터페이스·구현 클래스 반환 타입을 모두 잡는다.
            "com.posthog.server.PostHogInterface");

    /**
     * 공유 타입 규칙이 실제로 판정하는지 확인하는 관리자 빈이다. 목록의 타입 이름이 빈 선언 타입과 어긋나면(예: 인터페이스로 선언된 빈에
     * 구현 클래스 이름을 적음) 규칙이 아무것도 잡지 못한 채 통과하므로, 알려진 공유 타입 빈이 판정 대상에 드는지 함께 단언한다.
     */
    private static final Set<String> KNOWN_SHARED_TYPE_BEAN_METHODS = Set.of(
            "com.landy.admin.infra.analytics.AdminPostHogConfiguration.adminPostHog",
            "com.landy.admin.global.config.AdminClockConfig.adminClock");

    /**
     * 공유 타입이지만 기본 후보로 두는 예외다. 관리자 목록 API의 1부터 세는 page 입력은 통합 실행에서도 유지해야 하고 사용자 API는
     * Spring Data Pageable을 쓰지 않으므로, 이 customizer가 Boot 속성 기반 customizer를 대신하는 것이 의도된 동작이다.
     */
    private static final Set<String> DEFAULT_CANDIDATE_EXCEPTIONS =
            Set.of("com.landy.admin.infra.AdminWebMvcConfig.adminPageableCustomizer");

    private static final List<String> SPRING_DATA_AUDITING_TYPES = List.of(
            "org.springframework.data.jpa.domain.support.AuditingEntityListener",
            "org.springframework.data.annotation.CreatedDate",
            "org.springframework.data.annotation.LastModifiedDate",
            "org.springframework.data.annotation.CreatedBy",
            "org.springframework.data.annotation.LastModifiedBy",
            "org.springframework.data.jpa.repository.config.EnableJpaAuditing");

    private static final Map<String, String> ENTITY_NAME_PREFIXES =
            Map.of("landy-admin", "Admin", "contract-ocr", "ContractOcr");

    private static final Set<String> SHARED_MODULES = Set.of("core", "usecases", "web");

    private static final Set<String> MODULES_WITHOUT_SERVER_ENDPOINTS =
            Set.of("core", "contract-ocr", "landy-batch", "usecases");

    private static final Set<String> SERVER_ANNOTATIONS = Set.of(
            "org.springframework.stereotype.Controller",
            "org.springframework.web.bind.annotation.RestController",
            "org.springframework.web.bind.annotation.ControllerAdvice",
            "org.springframework.web.bind.annotation.RestControllerAdvice",
            "org.springframework.web.bind.annotation.RequestMapping",
            "org.springframework.web.bind.annotation.GetMapping",
            "org.springframework.web.bind.annotation.PostMapping",
            "org.springframework.web.bind.annotation.PutMapping",
            "org.springframework.web.bind.annotation.PatchMapping",
            "org.springframework.web.bind.annotation.DeleteMapping",
            "org.springframework.web.bind.annotation.ExceptionHandler");

    private static final List<String> SERVER_TYPE_PREFIXES = List.of(
            "jakarta.servlet.",
            "javax.servlet.",
            "org.springframework.web.context.",
            "org.springframework.web.servlet.",
            "org.springframework.web.method.");

    private static final String ROW_LOCK_ANNOTATION = "org.springframework.data.jpa.repository.Lock";

    private static final Pattern PACKAGE_DECLARATION = Pattern.compile("(?m)^\\s*package\\s+([\\w.]+)\\s*;");

    private static Path repositoryRoot;
    private static Map<String, String> modulesByClass;
    private static JavaClasses productionClasses;

    @BeforeAll
    static void importAllProductionClassesAndReadSourceOwnership() throws IOException {
        String configuredRoot = System.getProperty("landy.repoRoot");
        assertThat(configuredRoot)
                .as("Gradle이 저장소 루트를 landy.repoRoot 시스템 프로퍼티로 전달해야 한다")
                .isNotBlank();
        repositoryRoot = Path.of(configuredRoot).toAbsolutePath().normalize();
        modulesByClass = readSourceOwnership();
        productionClasses = new ClassFileImporter()
                .withImportOption(new ImportOption.DoNotIncludeTests())
                .withImportOption(new ImportOption.DoNotIncludeGradleTestFixtures())
                .withImportOption(new ImportOption.DoNotIncludePackageInfos())
                .importPackages("com.landy");
    }

    @Test
    void sourceOwnershipCoversEveryImportedProductionClass() {
        Set<String> importedTopLevelClasses = new TreeSet<>();
        for (JavaClass javaClass : productionClasses) {
            assertThat(javaClass.getSource())
                    .as("실제 bytecode를 읽어야 한다: %s", javaClass.getName())
                    .isPresent();
            importedTopLevelClasses.add(topLevelName(javaClass));
        }

        assertThat(importedTopLevelClasses)
                .as("%s개 모듈의 소스와 landy-apis 테스트가 실제 가져온 production 클래스가 정확히 대응해야 한다", MODULES.size())
                .containsExactlyInAnyOrderElementsOf(modulesByClass.keySet());
        for (String module : MODULES) {
            assertThat(importedTopLevelClasses.stream().filter(name -> module.equals(modulesByClass.get(name))))
                    .as("모듈을 빠뜨린 빈 검사이면 안 된다: %s", module)
                    .isNotEmpty();
        }
    }

    @Test
    void productionPackagesIdentifyTheirOwningModule() {
        Map<String, String> packageRoots = Map.of(
                "landy-apis", "com.landy.apis.",
                "landy-admin", "com.landy.admin.",
                "landy-batch", "com.landy.batch.",
                "core", "com.landy.core.",
                "usecases", "com.landy.usecases.",
                "web", "com.landy.web.",
                "contract-ocr", "com.landy.contractocr.");
        assertThat(packageRoots.keySet()).containsExactlyInAnyOrderElementsOf(MODULES);
        modulesByClass.forEach((className, module) -> assertThat(className)
                .as("%s의 패키지는 소유 모듈 %s를 드러내야 한다", className, module)
                .startsWith(packageRoots.get(module)));
    }

    @Test
    void modulesOnlyDependOnTheirAllowedProductionModules() {
        Set<String> violations = new TreeSet<>();
        for (JavaClass origin : productionClasses) {
            String originModule = requireOwner(origin);
            for (Dependency dependency : origin.getDirectDependenciesFromSelf()) {
                JavaClass target = dependency.getTargetClass().getBaseComponentType();
                if (!target.getName().startsWith("com.landy.")) {
                    continue;
                }
                String targetModule = requireOwner(target);
                if (!originModule.equals(targetModule)
                        && !ALLOWED_DEPENDENCIES.get(originModule).contains(targetModule)) {
                    violations.add(originModule + " -> " + targetModule + ": " + dependency.getDescription());
                }
            }
        }

        assertThat(violations).as("허용한 방향을 거슬러 모듈의 production 타입을 참조할 수 없다").isEmpty();
    }

    @Test
    void httpModulesDoNotDependOnPersistenceImplementationTypes() {
        DescribedPredicate<JavaClass> httpModules = DescribedPredicate.describe(
                "are owned by landy-apis or web",
                type -> type.getName().startsWith("com.landy.")
                        && Set.of("landy-apis", "web").contains(requireOwner(type)));
        noClasses()
                .that(httpModules)
                .should()
                .dependOnClassesThat()
                .resideInAnyPackage(
                        "..infra.persistence..",
                        "jakarta.persistence..",
                        "org.springframework.data.jpa..",
                        "org.springframework.data.repository..",
                        "org.springframework.jdbc..")
                .because("HTTP 모듈은 공용 업무 단계와 결과 타입을 사용하고 JPA/JDBC 구현을 참조하지 않는다")
                .check(productionClasses);
    }

    @Test
    void executionBootstrapsBelongToTheirOwningModules() {
        for (Map.Entry<String, String> bootstrap : EXECUTION_BOOTSTRAPS.entrySet()) {
            assertThat(modulesByClass.get(bootstrap.getKey()))
                    .as("%s 실행 진입점은 %s가 소유한다", bootstrap.getKey(), bootstrap.getValue())
                    .isEqualTo(bootstrap.getValue());
        }
    }

    @Test
    void apisOnlyOwnsTheApplicationEntrypointAndPresentationClasses() {
        List<String> apiClasses = modulesByClass.entrySet().stream()
                .filter(entry -> "landy-apis".equals(entry.getValue()))
                .map(Map.Entry::getKey)
                .toList();
        assertThat(apiClasses)
                .as("landy-apis에는 Application 진입점과 HTTP presentation만 둔다")
                .isNotEmpty()
                .allMatch(name -> name.equals(APPLICATION_ENTRYPOINT) || name.contains(".presentation."));
    }

    @Test
    void apiPresentationUsesPublicContractsWithoutDomainImplementationOrTransactionDetails() {
        DescribedPredicate<JavaClass> apiClasses = DescribedPredicate.describe(
                "are owned by landy-apis",
                type -> type.getName().startsWith("com.landy.") && "landy-apis".equals(requireOwner(type)));
        noClasses()
                .that(apiClasses)
                .should()
                .dependOnClassesThat()
                .resideInAnyPackage(
                        "..domain..",
                        "..implementation..",
                        "..infra..",
                        "org.springframework.transaction..",
                        "org.springframework.data..")
                .because("API presentation은 공개 Command로 usecases를 호출하고 domain·구현·트랜잭션 경계를 직접 참조하지 않는다")
                .check(productionClasses);
    }

    @Test
    void usecasesOnlyOwnsPublicContractsWithoutExecutionOrFrameworkDetails() {
        DescribedPredicate<JavaClass> publicContracts =
                DescribedPredicate.describe("are owned by usecases", type -> "usecases".equals(requireOwner(type)));
        noClasses()
                .that(publicContracts)
                .should()
                .dependOnClassesThat()
                .resideInAnyPackage(
                        "..domain..",
                        "..implementation..",
                        "..infra..",
                        "..presentation..",
                        "org.springframework..",
                        "jakarta.persistence..",
                        "org.hibernate..",
                        "jakarta.servlet..",
                        "io.micrometer..",
                        "software.amazon.awssdk..")
                .because("usecases에는 실행 빈·트랜잭션·저장소·관측 구현을 두지 않고 업무 호출 계약만 둔다")
                .check(productionClasses);
        List<JavaClass> entryPoints = productionClasses.stream()
                .filter(publicContracts)
                .filter(type -> type.getSimpleName().endsWith("UseCase"))
                .toList();
        assertThat(entryPoints).as("공개 업무 진입점은 인터페이스로 정의한다").isNotEmpty().allMatch(JavaClass::isInterface);
        for (JavaClass entryPoint : entryPoints) {
            assertThat(entryPoint.getMethods())
                    .as("%s는 실제 호출 계약을 가져야 한다", entryPoint.getName())
                    .isNotEmpty();
            assertThat(entryPoint.getAllSubclasses())
                    .as("%s의 실행 구현은 core에 한 개만 둔다", entryPoint.getName())
                    .filteredOn(type -> !type.isInterface())
                    .singleElement()
                    .satisfies(type -> assertThat(requireOwner(type)).isEqualTo("core"));
        }
    }

    @Test
    void adminLayerExemptionOnlyCoversLandyAdminClasses() {
        DescribedPredicate<JavaClass> adminLayer =
                JavaClass.Predicates.resideInAnyPackage(LayerDependencyRulesTest.ADMIN_LAYER_PACKAGES);
        List<JavaClass> adminLayerClasses =
                productionClasses.stream().filter(adminLayer).toList();

        // LayerDependencyRulesTest는 이 패키지에만 느슨한 계층 규칙을 적용한다. 다른 모듈이 같은 패키지로 규칙을 우회하지 못하게 한다.
        assertThat(adminLayerClasses)
                .as("관리자 계층 예외 패키지는 landy-admin 소유 클래스만 포함한다")
                .isNotEmpty()
                .allSatisfy(type -> assertThat(requireOwner(type))
                        .as("관리자 계층 예외 패키지의 소유 모듈: %s", type.getName())
                        .isEqualTo("landy-admin"));
    }

    @Test
    void coreDoesNotOwnCodeUsedOnlyOutsideTheUserPath() {
        // 호출자 판정은 통합 조립으로 함께 가져온 batch bytecode를 읽는다. 모듈이 빠지면 호출자가 없는 것처럼 보이므로
        // sourceOwnershipCoversEveryImportedProductionClass가 먼저 실패해야 한다.
        List<String> repositoryViolations = new ArrayList<>();
        for (JavaClass repository : productionClasses) {
            if (!"core".equals(requireOwner(repository))
                    || !repository.getSimpleName().endsWith("Repository")) continue;
            for (JavaMethod method : repository.getMethods()) {
                // 행 잠금 조회는 배치만 호출해도 사용자 쓰기와 같은 행을 직렬화하는 공유 규칙이므로 core가 소유한다. 관리자·
                // contract-ocr는 같은 잠금 규약을 자기 Repository의 @Lock 조회로 지키며 core 조회를 쓰지 않는다.
                if (method.isAnnotatedWith(ROW_LOCK_ANNOTATION)) continue;
                if (isUsedOnlyOutsideTheUserPath(method.getAccessesToSelf().stream()
                        .map(access -> access.getOriginOwner())
                        .toList())) {
                    repositoryViolations.add(method.getFullName());
                }
            }
        }
        assertThat(repositoryViolations)
                .as("배치만 쓰는 조회·변경은 배치 Repository가 소유하고 core에는 사용자 경로의 쿼리와 행 잠금만 남긴다")
                .isEmpty();

        // 중첩 builder처럼 자기 소스 파일 안에서 오는 참조는 사용처로 세지 않는다.
        List<String> typeViolations = productionClasses.stream()
                .filter(type ->
                        "core".equals(requireOwner(type)) && type.getName().equals(topLevelName(type)))
                .filter(type -> isUsedOnlyOutsideTheUserPath(type.getDirectDependenciesToSelf().stream()
                        .map(Dependency::getOriginClass)
                        .filter(origin -> !topLevelName(origin).equals(type.getName()))
                        .toList()))
                .map(JavaClass::getName)
                .sorted()
                .toList();
        assertThat(typeViolations).as("배치만 참조하는 타입은 core에 두지 않고 배치로 옮긴다").isEmpty();
    }

    @Test
    void sharedModulesDoNotOwnAdministrationTypes() {
        // core·usecases·web의 bytecode만 읽으므로 admin을 통합 조립에서 빼도 같은 검사가 유지된다.
        DescribedPredicate<JavaClass> sharedModules = DescribedPredicate.describe(
                "are owned by core, usecases or web", type -> SHARED_MODULES.contains(requireOwner(type)));
        List<String> sharedTypes = productionClasses.stream()
                .filter(sharedModules)
                .map(JavaClass::getName)
                .toList();
        assertThat(sharedTypes).as("공유 모듈의 production 클래스를 실제로 검사해야 한다").isNotEmpty();
        assertThat(productionClasses.stream()
                        .filter(sharedModules)
                        .filter(type -> type.getSimpleName().startsWith("Admin"))
                        .map(JavaClass::getName))
                .as("관리자 전용 명령·조회·엔티티·오류 타입은 landy-admin이 소유한다")
                .isEmpty();
        noClasses()
                .that(sharedModules)
                .should()
                .dependOnClassesThat()
                .haveSimpleNameStartingWith("Admin")
                .because("관리자 전용 업무 타입을 공유 모듈로 가져오지 않는다")
                .check(productionClasses);
    }

    @Test
    void onlyBatchDependsOnSpringBatch() {
        // 대상 타입은 패키지 이름으로 판정하므로 Spring Batch 라이브러리의 classpath 포함 여부와 무관하다.
        noClasses()
                .that(DescribedPredicate.describe(
                        "are owned by modules other than landy-batch",
                        type -> !"landy-batch".equals(requireOwner(type))))
                .should()
                .dependOnClassesThat()
                .resideInAPackage("org.springframework.batch..")
                .because("Job·Step·Tasklet·배치 메타데이터 접근은 landy-batch가 소유하고 core에는 배치 실행 타입을 두지 않는다")
                .check(productionClasses);
    }

    @Test
    void coreAndPublicContractsDoNotOwnOrReferenceOptionalOcrTypes() {
        DescribedPredicate<JavaClass> coreAndPublicContracts = DescribedPredicate.describe(
                "are owned by core or usecases",
                type -> Set.of("core", "usecases").contains(requireOwner(type)));
        // 전환 전 worker는 contract-ocr가 소유한다. 과거 저장 JSON·해시를 읽는 한정된 deprecated infra 경계만 예외다.
        assertThat(productionClasses.stream()
                        .filter(coreAndPublicContracts)
                        .filter(type -> !type.getName()
                                        .equals(
                                                "com.landy.core.rental.contract.infra.serialization.LegacyContractBillingFormat")
                                || !type.isAnnotatedWith(Deprecated.class))
                        .map(JavaClass::getSimpleName)
                        .filter(name -> name.startsWith("ContractOcr") || name.contains("Legacy")))
                .as("선택 분석·전환 전 worker 타입은 contract-ocr가 소유한다")
                .isEmpty();
        noClasses()
                .that(coreAndPublicContracts)
                .should()
                .dependOnClassesThat()
                .resideInAPackage("com.landy.contractocr..")
                .because("core와 공개 계약은 선택 분석 모듈 없이도 실행되어야 하며 정리에 필요한 스키마만 안다")
                .check(productionClasses);
    }

    @Test
    void contractUploadsAndReviewEntitiesDoNotMapOptionalOcrTables() {
        List<String> contractTables = new ArrayList<>();
        List<String> ocrTables = new ArrayList<>();
        Set<String> violations = new TreeSet<>();
        for (JavaClass entity : productionClasses) {
            if (!entity.isAnnotatedWith("jakarta.persistence.Entity")
                    || !entity.isAnnotatedWith("jakarta.persistence.Table")) {
                continue;
            }
            String table = (String) entity.getAnnotationOfType("jakarta.persistence.Table")
                    .get("name")
                    .orElse("");
            if (!table.startsWith("contract_")) {
                continue;
            }
            String owner = requireOwner(entity);
            if (table.startsWith("contract_ocr_")) {
                ocrTables.add(table);
                if (!owner.equals("contract-ocr")) {
                    violations.add(owner + ": " + entity.getName() + " -> " + table);
                }
            } else {
                contractTables.add(table);
            }
        }

        assertThat(contractTables)
                .as("업로드·검수·보관과 분석 소유 메타데이터는 일반 계약서 테이블에 매핑한다")
                .contains(
                        "contract_uploads",
                        "contract_documents",
                        "contract_sources",
                        "contract_capacity_gate",
                        "contract_idempotency_receipts",
                        "contract_storage_outbox",
                        "contract_stored_documents",
                        "contract_tenant_registration_receipts",
                        "contract_analysis_owners");
        assertThat(ocrTables).as("선택 분석·전환 전 worker 테이블도 실제로 검사해야 한다").isNotEmpty();
        assertThat(violations)
                .as("OCR 테이블의 엔티티는 선택 분석 모듈만 소유하고 일반 업로드·검수 경로에 가져오지 않는다")
                .isEmpty();
    }

    @Test
    void maintenanceKeepsItsExistingInboundDependencyBoundary() {
        DescribedPredicate<JavaClass> coreClasses = DescribedPredicate.describe(
                "are owned by core production sources",
                type -> type.getBaseComponentType().getName().startsWith("com.landy.")
                        && "core".equals(requireOwner(type)));
        DescribedPredicate<JavaClass> maintenanceClasses = DescribedPredicate.describe(
                "belong to the maintenance context",
                type -> type.getBaseComponentType().getPackageName().equals("com.landy.core.maintenance")
                        || type.getBaseComponentType().getPackageName().startsWith("com.landy.core.maintenance."));
        DescribedPredicate<JavaClass> maintenanceBusinessClasses = coreClasses.and(maintenanceClasses);
        DescribedPredicate<JavaClass> forbiddenOrigins = DescribedPredicate.describe(
                "are outside HTTP entry points and the maintenance business or batch context",
                type -> !"landy-apis".equals(requireOwner(type))
                        && !maintenanceBusinessClasses.test(type)
                        && !("landy-batch".equals(requireOwner(type))
                                && type.getPackageName().startsWith("com.landy.batch.maintenance.")));

        noClasses()
                .that(forbiddenOrigins)
                .should()
                .dependOnClassesThat(maintenanceBusinessClasses)
                .because("집수리 HTTP와 집수리 배치만 core의 집수리 업무를 호출하고 다른 업무의 역참조는 금지한다")
                .check(productionClasses);
    }

    @Test
    void lowerModulesDoNotDeclareOrDependOnServerEndpoints() {
        Set<String> violations = new TreeSet<>();
        for (JavaClass origin : productionClasses) {
            String module = requireOwner(origin);
            if (!MODULES_WITHOUT_SERVER_ENDPOINTS.contains(module)) {
                continue;
            }
            for (String annotation : SERVER_ANNOTATIONS) {
                if (origin.isAnnotatedWith(annotation) || origin.isMetaAnnotatedWith(annotation)) {
                    violations.add(module + ": " + origin.getName() + " uses server annotation " + annotation);
                }
            }
            for (Dependency dependency : origin.getDirectDependenciesFromSelf()) {
                String target =
                        dependency.getTargetClass().getBaseComponentType().getName();
                if (SERVER_ANNOTATIONS.contains(target)
                        || SERVER_TYPE_PREFIXES.stream().anyMatch(target::startsWith)) {
                    violations.add(module + ": " + dependency.getDescription());
                }
            }
        }

        // RestClient, HttpExchange, RequestBody 등 outbound HTTP 타입은 이 금지 목록에 포함하지 않는다.
        // Actuator의 BatchActivityEndpoint도 MVC Controller가 아닌 batch 운영 기능이므로 허용한다.
        assertThat(violations)
                .as("하위 모듈은 HTTP 서버 진입점과 Servlet·WebMVC 타입을 소유하지 않는다")
                .isEmpty();
    }

    @Test
    void publicErrorsDoNotOwnProblemTypeUris() {
        // 공개 오류의 usecases 패키지만 검사하며 web의 HTTP handler는 포함하지 않는다.
        DescribedPredicate<JavaClass> publicErrors = DescribedPredicate.describe(
                "are usecases-owned error contracts",
                type -> (type.getPackageName().equals("com.landy.usecases.global.exception")
                                || type.getPackageName().startsWith("com.landy.usecases.global.exception."))
                        && "usecases".equals(requireOwner(type)));

        // Spring HTTP 타입은 usecases 전체의 org.springframework.. 금지가 막는다. JDK URI만 여기서 따로 막는다.
        noClasses()
                .that(publicErrors)
                .should()
                .dependOnClassesThat()
                .haveFullyQualifiedName("java.net.URI")
                .because("usecases 오류 계약은 업무 코드·메시지만 소유하고 HTTP 상태·problem URI 매핑은 web(ErrorCodeHttpMapper)이 담당한다")
                .check(productionClasses);
    }

    @Test
    void batchDoesNotDependOnInteractiveAuthenticationService() {
        noClasses()
                .that(DescribedPredicate.describe(
                        "are owned by landy-batch", type -> "landy-batch".equals(requireOwner(type))))
                .should()
                .dependOnClassesThat()
                .haveFullyQualifiedName("com.landy.core.auth.application.AuthService")
                .because("토큰 이력 정리는 인증 Service를 거치지 않고 기존 구현 객체의 독립 트랜잭션을 호출한다")
                .check(productionClasses);
    }

    @Test
    void schedulingUsesExplicitBatchLifecycleInsteadOfAnnotations() {
        for (String annotation : List.of(
                "org.springframework.scheduling.annotation.Scheduled",
                "org.springframework.scheduling.annotation.Schedules",
                "org.springframework.scheduling.annotation.EnableScheduling")) {
            noClasses()
                    .should()
                    .dependOnClassesThat()
                    .haveFullyQualifiedName(annotation)
                    .because("예약은 landy-batch의 TaskScheduler와 명시적 생명주기로 관리한다")
                    .check(productionClasses);
        }
    }

    @Test
    void coreRepositoryMethodsAllHaveAProductionCaller() {
        // 관리자·contract-ocr가 core를 떠난 뒤 그들만 부르던 조회·변경이 남지 않게 한다. 호출자 집합이 비면 위 규칙은 판정하지 않으므로
        // 호출자 없음을 따로 막는다. 같은 메서드 안의 재귀 호출과 테스트 호출은 사용처로 세지 않는다.
        List<String> uncalled = new ArrayList<>();
        for (JavaClass repository : productionClasses) {
            if (!"core".equals(requireOwner(repository))
                    || !repository.getName().equals(topLevelName(repository))
                    || !repository.getSimpleName().endsWith("Repository")) {
                continue;
            }
            for (JavaMethod method : repository.getMethods()) {
                if (method.getModifiers().contains(JavaModifier.SYNTHETIC)
                        || method.getModifiers().contains(JavaModifier.BRIDGE)) {
                    continue;
                }
                boolean called = method.getAccessesToSelf().stream()
                        .anyMatch(access -> !access.getOrigin().equals(method));
                if (!called) {
                    uncalled.add(method.getFullName());
                }
            }
        }

        assertThat(uncalled)
                .as("core Repository의 메서드는 production 호출자가 있어야 한다. 호출자가 사라지면 메서드를 지운다")
                .isEmpty();
    }

    @Test
    void dataModelOnlyModulesDoNotNameOtherModulesInAnnotationStrings() {
        // JPQL의 enum 상수 FQN, 조건부 클래스 이름처럼 bytecode 의존으로 잡히지 않는 문자열 결합을 막는다.
        Set<String> violations = new TreeSet<>();
        for (JavaClass type : dataModelOnlyClasses()) {
            List<String> ownPrefixes = DATA_MODEL_ONLY_MODULES.get(requireOwner(type));
            for (AnnotatedString value : annotationStrings(type)) {
                Matcher name = LANDY_NAME.matcher(value.value());
                while (name.find()) {
                    String landyName = name.group();
                    if (ownPrefixes.stream()
                            .noneMatch(own -> landyName.equals(own) || landyName.startsWith(own + "."))) {
                        violations.add(value.location() + " @" + value.annotation() + " -> " + landyName);
                    }
                }
            }
        }

        assertThat(violations)
                .as("관리자·contract-ocr의 어노테이션 문자열은 자기 모듈 밖 Landy 타입·패키지 이름을 쓰지 않는다")
                .isEmpty();
    }

    @Test
    void dataModelOnlyModulesQualifyOnlyTheirOwnOrBootBeans() {
        Set<String> violations = new TreeSet<>();
        for (JavaClass type : dataModelOnlyClasses()) {
            for (AnnotatedString value : annotationStrings(type)) {
                if (!value.annotation().equals("org.springframework.beans.factory.annotation.Qualifier")) {
                    continue;
                }
                boolean own = OWN_BEAN_NAME_PREFIXES.stream().anyMatch(value.value()::startsWith);
                if (!own && !ALLOWED_FOREIGN_QUALIFIERS.contains(value.value())) {
                    violations.add(value.location() + " @Qualifier(\"" + value.value() + "\")");
                }
            }
        }

        assertThat(violations)
                .as("관리자·contract-ocr는 core 빈 이름(예: SLACK_WEBHOOK)에 기대지 않고 admin*·contractOcr* 빈만 이름으로 주입받는다")
                .isEmpty();
    }

    @Test
    void dataModelOnlyModulesRegisterBeansOnlyWithTheirModulePrefix() {
        Set<String> violations = new TreeSet<>();
        for (JavaClass type : dataModelOnlyClasses()) {
            // callback HTTP까지 실제 소유 모듈을 기준으로 빈 이름을 구분한다.
            String prefix = "contract-ocr".equals(requireOwner(type)) ? "contractOcr" : "admin";
            violations.addAll(beanNamespaceViolations(type, prefix));
        }

        assertThat(violations)
                .as("관리자·contract-ocr의 실제 컴포넌트·Repository·@Bean 이름과 별칭은 자기 모듈 접두로 시작해야 한다")
                .isEmpty();
    }

    @Test
    void beanNamespaceRuleRejectsDefaultNamesExplicitNamesAndFactoryAliasesOutsideTheModule() {
        JavaClasses probes = new ClassFileImporter()
                .importClasses(
                        ComponentWithoutModulePrefix.class,
                        ExplicitForeignComponent.class,
                        AdminFactoryAliasProbe.class);

        assertThat(beanNamespaceViolations(probes.get(ComponentWithoutModulePrefix.class), "contractOcr"))
                .singleElement()
                .asString()
                .contains(" -> moduleDependencyRulesTest.ComponentWithoutModulePrefix");
        assertThat(beanNamespaceViolations(probes.get(ExplicitForeignComponent.class), "contractOcr"))
                .singleElement()
                .asString()
                .contains("adminForeignComponent");
        assertThat(beanNamespaceViolations(probes.get(AdminFactoryAliasProbe.class), "admin"))
                .singleElement()
                .asString()
                .contains("foreignAlias");
    }

    private static Set<String> beanNamespaceViolations(JavaClass type, String prefix) {
        Set<String> violations = new TreeSet<>();
        if (type.isAnnotatedWith(Component.class)
                || type.isMetaAnnotatedWith(Component.class)
                || (type.isInterface() && type.isAssignableTo("org.springframework.data.repository.Repository"))) {
            String name = AnnotationBeanNameGenerator.INSTANCE.generateBeanName(
                    new AnnotatedGenericBeanDefinition(type.reflect()), new DefaultListableBeanFactory());
            if (!name.startsWith(prefix)) {
                violations.add(type.getName() + " -> " + name);
            }
        }
        for (JavaMethod method : type.getMethods()) {
            if (!method.isAnnotatedWith(Bean.class)) {
                continue;
            }
            Bean bean = AnnotatedElementUtils.findMergedAnnotation(method.reflect(), Bean.class);
            List<String> names = bean.name().length == 0 ? List.of(method.getName()) : List.of(bean.name());
            for (String name : names) {
                if (!name.startsWith(prefix)) {
                    violations.add(method.getFullName() + " -> " + name);
                }
            }
        }
        return violations;
    }

    @Component
    private static class ComponentWithoutModulePrefix {}

    @Component("adminForeignComponent")
    private static class ExplicitForeignComponent {}

    @Configuration("adminFactoryAliasProbe")
    private static class AdminFactoryAliasProbe {

        @Bean(name = {"adminOwnedBean", "foreignAlias"})
        String adminOwnedBean() {
            return "probe";
        }
    }

    @Test
    void dataModelOnlyModulesDoNotRegisterSharedTypesAsDefaultCandidates() throws Exception {
        List<Class<?>> sharedTypes = new ArrayList<>();
        for (String name : SHARED_BEAN_TYPES) {
            sharedTypes.add(Class.forName(name, false, ModuleDependencyRulesTest.class.getClassLoader()));
        }
        Set<String> violations = new TreeSet<>();
        Set<String> sharedTypeBeanMethods = new TreeSet<>();
        int beanMethods = 0;
        for (JavaClass type : dataModelOnlyClasses()) {
            for (JavaMethod method : type.getMethods()) {
                if (!method.isAnnotatedWith("org.springframework.context.annotation.Bean")) {
                    continue;
                }
                beanMethods++;
                Class<?> returnType = method.reflect().getReturnType();
                boolean shared = sharedTypes.stream().anyMatch(sharedType -> sharedType.isAssignableFrom(returnType));
                boolean defaultCandidate = method.getAnnotationOfType("org.springframework.context.annotation.Bean")
                        .get("defaultCandidate")
                        .map(Boolean.class::cast)
                        .orElse(true);
                String name = type.getName() + "." + method.getName();
                if (shared) {
                    sharedTypeBeanMethods.add(name);
                }
                if (shared && defaultCandidate && !DEFAULT_CANDIDATE_EXCEPTIONS.contains(name)) {
                    violations.add(name + " -> " + returnType.getName());
                }
            }
        }

        assertThat(beanMethods).as("관리자·contract-ocr의 @Bean 메서드를 실제로 검사해야 한다").isPositive();
        assertThat(sharedTypeBeanMethods)
                .as("공유 타입 목록이 실제 빈 선언 타입과 맞아야 규칙이 위반을 잡는다")
                .containsAll(KNOWN_SHARED_TYPE_BEAN_METHODS);
        assertThat(violations)
                .as("공유 타입 빈은 defaultCandidate=false와 admin*·contractOcr* qualifier로만 만든다. 기본 후보이면 통합 실행에서 주입이"
                        + " 모호해지거나 Boot 자동 구성이 꺼진다")
                .isEmpty();
    }

    @Test
    void dataModelOnlyModulesDoNotUseSpringDataAuditing() {
        Set<String> violations = new TreeSet<>();
        for (JavaClass type : dataModelOnlyClasses()) {
            for (Dependency dependency : type.getDirectDependenciesFromSelf()) {
                String target =
                        dependency.getTargetClass().getBaseComponentType().getName();
                if (SPRING_DATA_AUDITING_TYPES.contains(target)) {
                    violations.add(dependency.getDescription());
                }
            }
            for (AnnotatedString annotation : annotationUses(type)) {
                if (SPRING_DATA_AUDITING_TYPES.contains(annotation.annotation())) {
                    violations.add(annotation.location() + " @" + annotation.annotation());
                }
            }
        }

        assertThat(violations)
                .as("관리자·contract-ocr는 자기 감사 리스너로 시각을 채운다. Spring Data auditing은 core의 @EnableJpaAuditing에 몰래 기대고"
                        + " 단독 실행에서는 값을 비운다")
                .isEmpty();
    }

    @Test
    void entityNamesOfDataModelOnlyModulesCarryTheModulePrefix() {
        Set<String> violations = new TreeSet<>();
        int entities = 0;
        for (JavaClass type : dataModelOnlyClasses()) {
            if (!type.isAnnotatedWith("jakarta.persistence.Entity")) {
                continue;
            }
            entities++;
            String declared = (String) type.getAnnotationOfType("jakarta.persistence.Entity")
                    .get("name")
                    .orElse("");
            String entityName = declared.isEmpty() ? type.getSimpleName() : declared;
            String prefix = ENTITY_NAME_PREFIXES.get(requireOwner(type));
            if (!entityName.startsWith(prefix) || !entityName.equals(type.getSimpleName())) {
                violations.add(type.getName() + " -> " + entityName);
            }
        }

        assertThat(entities).as("관리자·contract-ocr 엔티티를 실제로 검사해야 한다").isPositive();
        assertThat(violations)
                .as("통합 영속성 단위에서 core 엔티티 이름과 겹치지 않게 관리자는 Admin*, contract-ocr는 ContractOcr* 클래스 이름을 엔티티" + " 이름으로 쓴다")
                .isEmpty();
    }

    private static List<JavaClass> dataModelOnlyClasses() {
        List<JavaClass> classes = productionClasses.stream()
                .filter(type -> DATA_MODEL_ONLY_MODULES.containsKey(requireOwner(type)))
                .toList();
        assertThat(classes).as("관리자·contract-ocr의 production 클래스를 실제로 검사해야 한다").isNotEmpty();
        return classes;
    }

    /** 클래스·필드·메서드·생성자·파라미터에 붙은 어노테이션의 문자열 값(배열·중첩 어노테이션 포함)이다. */
    private static List<AnnotatedString> annotationStrings(JavaClass type) {
        List<AnnotatedString> values = new ArrayList<>();
        for (AnnotationSite site : annotationSites(type)) {
            String annotation = site.annotation().getRawType().getName();
            for (Object property : site.annotation().getProperties().values()) {
                collectStrings(property, site.location(), annotation, values);
            }
        }
        return values;
    }

    /** 클래스·필드·메서드·생성자·파라미터에 붙은 어노테이션 타입이다(값은 비운다). */
    private static List<AnnotatedString> annotationUses(JavaClass type) {
        return annotationSites(type).stream()
                .map(site -> new AnnotatedString(
                        site.location(), site.annotation().getRawType().getName(), ""))
                .toList();
    }

    private static List<AnnotationSite> annotationSites(JavaClass type) {
        List<AnnotationSite> sites = new ArrayList<>();
        type.getAnnotations().forEach(annotation -> sites.add(new AnnotationSite(type.getName(), annotation)));
        for (JavaField field : type.getFields()) {
            field.getAnnotations()
                    .forEach(annotation -> sites.add(new AnnotationSite(field.getFullName(), annotation)));
        }
        for (JavaCodeUnit codeUnit : type.getCodeUnits()) {
            codeUnit.getAnnotations()
                    .forEach(annotation -> sites.add(new AnnotationSite(codeUnit.getFullName(), annotation)));
            for (JavaParameter parameter : codeUnit.getParameters()) {
                parameter
                        .getAnnotations()
                        .forEach(annotation -> sites.add(
                                new AnnotationSite(codeUnit.getFullName() + "#" + parameter.getIndex(), annotation)));
            }
        }
        return sites;
    }

    private static void collectStrings(Object value, String location, String annotation, List<AnnotatedString> into) {
        if (value instanceof String string) {
            into.add(new AnnotatedString(location, annotation, string));
        } else if (value instanceof JavaAnnotation<?> nested) {
            String nestedName = nested.getRawType().getName();
            nested.getProperties().values().forEach(property -> collectStrings(property, location, nestedName, into));
        } else if (value != null && value.getClass().isArray()) {
            for (int index = 0; index < java.lang.reflect.Array.getLength(value); index++) {
                collectStrings(java.lang.reflect.Array.get(value, index), location, annotation, into);
            }
        }
    }

    private record AnnotationSite(String location, JavaAnnotation<?> annotation) {}

    private record AnnotatedString(String location, String annotation, String value) {}

    /** production 참조가 하나 이상 있고 모두 사용자 경로 밖(배치)에서 오는지 판정한다. */
    private static boolean isUsedOnlyOutsideTheUserPath(List<JavaClass> origins) {
        Set<String> originModules = new TreeSet<>();
        for (JavaClass origin : origins) {
            originModules.add(requireOwner(origin));
        }
        return !originModules.isEmpty() && NON_USER_PATH_MODULES.containsAll(originModules);
    }

    private static String moduleDirectory(String module) {
        return Set.of("core", "contract-ocr", "web", "usecases").contains(module) ? "modules/" + module : module;
    }

    private static Map<String, String> readSourceOwnership() throws IOException {
        Map<String, String> owners = new LinkedHashMap<>();
        Map<String, Path> sourcePaths = new LinkedHashMap<>();
        for (String module : MODULES) {
            Path sourceRoot = repositoryRoot.resolve(moduleDirectory(module)).resolve("src/main/java");
            assertThat(sourceRoot).as("모듈의 production 소스 경로: %s", module).isDirectory();
            List<Path> javaFiles;
            try (Stream<Path> files = Files.walk(sourceRoot)) {
                javaFiles = files.filter(Files::isRegularFile)
                        .filter(path -> path.toString().endsWith(".java"))
                        .filter(path -> !Set.of("package-info.java", "module-info.java")
                                .contains(path.getFileName().toString()))
                        .sorted()
                        .toList();
            }
            assertThat(javaFiles)
                    .as("각 모듈은 실제 production 클래스를 가져야 한다: %s", module)
                    .isNotEmpty();
            for (Path source : javaFiles) {
                Matcher declaration = PACKAGE_DECLARATION.matcher(Files.readString(source));
                assertThat(declaration.find())
                        .as("package 선언이 필요하다: %s", source)
                        .isTrue();
                String fileName = source.getFileName().toString();
                String className = declaration.group(1) + "." + fileName.substring(0, fileName.length() - 5);
                assertThat(className).as("Landy production 클래스: %s", source).startsWith("com.landy.");
                Path previous = sourcePaths.putIfAbsent(className, source);
                assertThat(previous)
                        .as("같은 FQCN이 두 소스에 있으면 안 된다: %s (%s, %s)", className, previous, source)
                        .isNull();
                owners.put(className, module);
            }
        }
        return Map.copyOf(owners);
    }

    private static String requireOwner(JavaClass javaClass) {
        String topLevel = topLevelName(javaClass);
        String owner = modulesByClass.get(topLevel);
        assertThat(owner)
                .as("모든 Landy production 타입의 소유 모듈을 알아야 한다: %s", javaClass.getName())
                .isNotNull();
        return owner;
    }

    private static String topLevelName(JavaClass javaClass) {
        String name = javaClass.getBaseComponentType().getName();
        int nestedTypeSeparator = name.indexOf('$');
        return nestedTypeSeparator < 0 ? name : name.substring(0, nestedTypeSeparator);
    }
}

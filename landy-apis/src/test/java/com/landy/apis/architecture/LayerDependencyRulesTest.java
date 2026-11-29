package com.landy.apis.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;

import org.springframework.stereotype.Component;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.Dependency;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.domain.JavaField;
import com.tngtech.archunit.core.domain.JavaMethod;
import com.tngtech.archunit.core.domain.JavaModifier;
import com.tngtech.archunit.core.domain.JavaParameter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.library.dependencies.SliceAssignment;
import com.tngtech.archunit.library.dependencies.SliceIdentifier;

@AnalyzeClasses(packages = "com.landy", importOptions = ImportOption.DoNotIncludeTests.class)
class LayerDependencyRulesTest {

    /**
     * landy-admin이 소유하는 관리자 계층 패키지다. 엄격한 계층 규칙 중 일부를 이 패키지에만 면제한다.
     *
     * <p>관리자 로직이 core 업무·엔티티·공개 usecases 계약을 오염시키지 않는 것이 우선이다. 그래서 관리자 진입점은
     * 별도 Command·UseCase 없이 관리자 소유 엔티티·Repository나 공유 core implementation을 직접 호출하거나 요청 DTO에서
     * 값을 만들 수 있다. 면제는 "단계를 건너뛰는" 규칙에만 적용하고 방향 역전(application→presentation,
     * implementation→application)과 서비스 간 조립 금지는 유지한다. core·contract-ocr·landy-batch는 면제하지 않는다.
     * 이 패키지가 landy-admin 소유인지는 {@link ModuleDependencyRulesTest}가 확인한다.
     * → docs/ARCHITECTURE.md "관리자 계층의 예외"
     */
    static final String[] ADMIN_LAYER_PACKAGES = {"com.landy.admin.."};

    private static final DescribedPredicate<JavaClass> ADMIN_LAYER =
            JavaClass.Predicates.resideInAnyPackage(ADMIN_LAYER_PACKAGES);

    private static final SliceAssignment CORE_CONTEXTS = new SliceAssignment() {
        @Override
        public SliceIdentifier getIdentifierOf(JavaClass javaClass) {
            String packageName = javaClass.getPackageName();
            // 모듈 루트는 소유권, 그 아래 업무는 컨텍스트다. 기존 모듈 간 업무 순환 검사 범위를 유지한다.
            packageName = packageName.replaceFirst("^com\\.landy\\.(apis|core|usecases|web|batch)\\.", "com.landy.");
            if (!packageName.contains(".application")
                    && !packageName.contains(".implementation")
                    && !packageName.contains(".domain")) {
                return SliceIdentifier.ignore();
            }
            if (packageName.startsWith("com.landy.rental.")) {
                return SliceIdentifier.of("rental");
            }
            if (packageName.startsWith("com.landy.auth.") || packageName.startsWith("com.landy.user.")) {
                return SliceIdentifier.of("identity");
            }
            if (packageName.startsWith("com.landy.notification.")) {
                return SliceIdentifier.of("notification");
            }
            if (packageName.startsWith("com.landy.contractocr.")) {
                return SliceIdentifier.of("contractocr");
            }
            if (packageName.startsWith("com.landy.maintenance.")) {
                return SliceIdentifier.of("maintenance");
            }
            if (packageName.startsWith("com.landy.sms.")) {
                return SliceIdentifier.of("messaging");
            }
            if (packageName.startsWith("com.landy.bootstrap.")) {
                return SliceIdentifier.of("bootstrap");
            }

            if (packageName.startsWith("com.landy.feedback.")) {
                return SliceIdentifier.of("feedback");
            }
            return SliceIdentifier.ignore();
        }

        @Override
        public String getDescription() {
            return "modular monolith core contexts";
        }
    };

    @ArchTest
    static void requestBodiesAreConvertedToApplicationCommands(JavaClasses classes) {
        List<String> checked = new ArrayList<>();
        for (JavaClass controller : classes) {
            if (!controller.isAnnotatedWith(RestController.class)) continue;
            // 관리자 요청은 Command 없이 도메인 값(toData())이나 값 인자로 core 업무 단계에 바로 전달할 수 있다.
            if (ADMIN_LAYER.test(controller)) continue;
            for (JavaMethod method : controller.getMethods()) {
                for (JavaParameter parameter : method.getParameters()) {
                    if (!parameter.isAnnotatedWith(RequestBody.class)) continue;
                    JavaClass request = parameter.getRawType();
                    JavaMethod conversion = request.getMethod("toCommand");
                    assertThat(conversion.getRawReturnType().getPackageName())
                            .as("%s의 command는 application 소유여야 한다", request.getName())
                            .contains(".application.");
                    assertThat(conversion.getRawReturnType().getSimpleName()).endsWith("Command");
                    assertThat(method.getMethodCallsFromSelf())
                            .as("%s에서 요청 DTO를 command로 변환해야 한다", method.getFullName())
                            .anyMatch(call -> call.getTarget().getOwner().equals(request)
                                    && call.getTarget().getName().equals("toCommand"));
                    checked.add(method.getFullName());
                }
            }
        }
        assertThat(checked).as("실제 HTTP 본문 진입점이 검사되어야 한다").isNotEmpty();
    }

    @ArchTest
    static void applicationBeansDoNotComposeOtherApplicationBeans(JavaClasses classes) {
        List<String> violations = new ArrayList<>();
        List<String> checked = new ArrayList<>();
        for (JavaClass owner : classes) {
            if (!isApplicationBean(owner)) continue;
            checked.add(owner.getName());
            for (Dependency dependency : owner.getDirectDependenciesFromSelf()) {
                JavaClass target = dependency.getTargetClass();
                if (!owner.equals(target) && isApplicationBean(target)) {
                    violations.add(dependency.getDescription());
                }
            }
        }
        assertThat(checked).as("실제 application 실행 빈을 검사해야 한다").isNotEmpty();
        assertThat(violations)
                .as("서비스 간 재사용은 implementation 작업으로 추출한다. DTO·command·read model·출력 포트는 공유 계약이다")
                .isEmpty();
    }

    private static boolean isApplicationBean(JavaClass type) {
        return type.getPackageName().contains(".application")
                && !type.isInterface()
                && (type.isAnnotatedWith(Component.class) || type.isMetaAnnotatedWith(Component.class));
    }

    @ArchTest
    static void applicationBeansInjectOnlyNamedImplementationSteps(JavaClasses classes) {
        List<String> checked = new ArrayList<>();
        for (JavaClass applicationBean : classes) {
            if (!isApplicationBean(applicationBean)) continue;
            // core Service는 단계가 하나여도 implementation만 조립한다. 관리자 Service만 Repository 등을 직접 쓸 수 있다.
            boolean adminLayer = ADMIN_LAYER.test(applicationBean);
            for (JavaField collaborator : applicationBean.getFields()) {
                if (collaborator.getModifiers().contains(JavaModifier.STATIC)) continue;
                checked.add(collaborator.getFullName());
                JavaClass collaboratorType = collaborator.getRawType();
                if (!adminLayer) {
                    assertThat(collaboratorType.getPackageName())
                            .as("%s는 implementation 업무 단계만 주입받는다", collaborator.getFullName())
                            .contains(".implementation");
                }
                String typeName = collaboratorType.getSimpleName();
                assertThat(collaborator.getName())
                        .as("%s의 이름은 조립하는 업무 타입을 드러낸다", collaborator.getFullName())
                        .isEqualTo(Character.toLowerCase(typeName.charAt(0)) + typeName.substring(1));
            }
        }
        assertThat(checked).as("실제 서비스 협력 객체를 검사해야 한다").isNotEmpty();
    }

    @ArchTest
    static final ArchRule DOMAIN_DOES_NOT_DEPEND_ON_OUTER_LAYERS = noClasses()
            .that()
            .resideInAPackage("..domain..")
            .should()
            .dependOnClassesThat()
            .resideInAnyPackage("..application..", "..implementation..", "..presentation..", "..infra..")
            .because("domain 상태와 규칙은 외부 계층과 독립적이어야 한다");

    @ArchTest
    static final ArchRule APPLICATION_DOES_NOT_DEPEND_ON_PRESENTATION = noClasses()
            .that()
            .resideInAPackage("..application..")
            .should()
            .dependOnClassesThat()
            .resideInAPackage("..presentation..")
            .because("HTTP 요청은 진입점에서 command로 변환하고 application은 HTTP DTO를 참조하지 않는다");

    // 관리자 Service는 단계를 건너뛰어 Repository를 직접 쓸 수 있으므로 아래 두 규칙에서 제외한다.
    @ArchTest
    static final ArchRule APPLICATION_ASSEMBLES_WORK_WITHOUT_PERSISTENCE_DETAILS = noClasses()
            .that()
            .resideInAPackage("..application..")
            .and()
            .resideOutsideOfPackages(ADMIN_LAYER_PACKAGES)
            .should()
            .dependOnClassesThat()
            .resideInAnyPackage(
                    "..infra..",
                    "jakarta.persistence..",
                    "org.hibernate..",
                    "org.springframework.data.jpa..",
                    "org.springframework.data.repository..",
                    "org.springframework.jdbc..")
            .because("조회·저장·잠금은 implementation이 담당하고 application은 업무 단계만 조립한다");

    @ArchTest
    static final ArchRule APPLICATION_DOES_NOT_DECODE_INFRASTRUCTURE_PAYLOADS = noClasses()
            .that()
            .resideInAPackage("..application..")
            .and()
            .resideOutsideOfPackages(ADMIN_LAYER_PACKAGES)
            .should()
            .dependOnClassesThat(DescribedPredicate.describe(
                    "are JSON serialization implementations",
                    type -> List.of(
                                    "tools.jackson.databind.ObjectMapper",
                                    "tools.jackson.databind.json.JsonMapper",
                                    "com.fasterxml.jackson.databind.ObjectMapper",
                                    "com.fasterxml.jackson.databind.json.JsonMapper")
                            .contains(type.getName())))
            .because("payload 해석은 하위 작업에 맡기고 application은 해석된 작업을 조립한다");

    @ArchTest
    static final ArchRule IMPLEMENTATION_DOES_NOT_CALL_APPLICATION_BEANS = noClasses()
            .that()
            .resideInAPackage("..implementation..")
            .should()
            .dependOnClassesThat(DescribedPredicate.describe(
                    "are executable application beans or public inbound use cases",
                    type -> type.getPackageName().contains(".application")
                            && ((type.isInterface() && type.getSimpleName().endsWith("UseCase"))
                                    || (!type.isInterface()
                                            && (type.isAnnotatedWith(Component.class)
                                                    || type.isMetaAnnotatedWith(Component.class))))))
            .because("하위 업무 단계는 상위 유스케이스를 다시 호출하지 않는다. Command·DTO·출력 포트는 계약으로 공유할 수 있다");

    @ArchTest
    static final ArchRule IMPLEMENTATION_DOES_NOT_DEPEND_ON_PRESENTATION = noClasses()
            .that()
            .resideInAPackage("..implementation..")
            .should()
            .dependOnClassesThat()
            .resideInAPackage("..presentation..")
            .because("업무 단계는 HTTP 입력·컨트롤러와 독립적으로 재사용한다");

    // 관리자 진입점은 core implementation이나 Repository를 직접 호출할 수 있으므로 제외한다.
    @ArchTest
    static final ArchRule INBOUND_ENDPOINTS_DO_NOT_ACCESS_REPOSITORIES = noClasses()
            .that()
            .resideInAPackage("..presentation..")
            .and()
            .resideOutsideOfPackages(ADMIN_LAYER_PACKAGES)
            .should()
            .dependOnClassesThat()
            .haveSimpleNameEndingWith("Repository")
            .because("HTTP와 scheduler 진입점은 application use case를 통해 데이터에 접근해야 한다");

    @ArchTest
    static final ArchRule DOMAIN_DOES_NOT_CONTAIN_READ_MODEL_SNAPSHOTS = noClasses()
            .that()
            .resideInAPackage("..domain..")
            .should()
            .haveSimpleNameEndingWith("Snapshot")
            .because("응답 조립용 snapshot은 application read model에 속한다");

    @ArchTest
    static final ArchRule CORE_CONTEXTS_ARE_FREE_OF_CYCLES = slices().assignedFrom(CORE_CONTEXTS)
            .namingSlices("$1")
            .should()
            .beFreeOfCycles()
            .because("핵심 bounded context 간 의존성은 단방향이어야 한다");
}

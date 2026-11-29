package com.landy.contractocr.domain.type;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import com.landy.core.rental.contract.domain.type.ContractAnalysisStage;
import com.landy.core.rental.contract.domain.type.ContractAnalysisStatus;
import com.landy.core.rental.contract.domain.type.ContractDecisionStatus;
import com.landy.core.rental.contract.domain.type.ContractFailureType;
import com.landy.core.rental.contract.domain.type.ContractJobStatus;
import com.landy.core.rental.contract.domain.type.ContractSourceStatus;
import com.landy.core.rental.contract.domain.type.ContractStoredDocumentStatus;
import com.landy.core.rental.tenant.domain.type.BillingCycle;
import com.landy.core.rental.tenant.domain.type.BillingTiming;
import com.landy.core.rental.tenant.domain.type.ContractType;
import com.landy.usecases.rental.contract.application.type.ExternalContractAnalysisStage;
import com.landy.usecases.rental.contract.application.type.ExternalContractAnalysisStatus;
import com.landy.usecases.rental.contract.application.type.ExternalContractDecisionStatus;
import com.landy.usecases.rental.contract.application.type.ExternalContractFailureType;
import com.landy.usecases.rental.contract.application.type.ExternalContractJobStatus;
import com.landy.usecases.rental.contract.application.type.ExternalContractSourceStatus;
import com.landy.usecases.rental.contract.application.type.ExternalContractStoredDocumentStatus;
import com.landy.usecases.rental.tenant.application.type.ExternalBillingCycle;
import com.landy.usecases.rental.tenant.application.type.ExternalBillingTiming;
import com.landy.usecases.rental.tenant.application.type.ExternalContractType;

/**
 * contract-ocr가 복제한 계약서 저장·응답 어휘 enum이 사용자 경로(core)와 공개 계약(usecases)의 같은 어휘와 상수 이름·순서가
 * 같은지 대조한다.
 *
 * <p>{@code contract_ocr_*} 테이블 어휘는 contract-ocr가 한 벌만 소유하고 관리자는 그것을 쓴다. 상수가 어긋나면 사용자 앱이
 * 저장한 값을 읽지 못하거나, 관리자·worker가 쓴 값을 사용자 앱이 읽지 못한다. 초안 JSON 어휘(계약 유형·청구 조건·warning)는
 * 저장된 초안과 등록 영수증 해시가 상수 이름으로 직렬화되어 있어 함께 대조한다. 대응표는 {@link #MIRRORS}이며 한 행이
 * (contract-ocr enum, core enum 또는 없음, usecases enum 또는 없음)이다. {@code com.landy.contractocr.domain.type}의 enum은
 * 대응표에 있거나 core에 대응 어휘가 없는 contract-ocr 소유 enum({@link #CONTRACT_OCR_OWNED}) 중 하나여야 한다.
 */
class ContractOcrEnumVocabularyCoreContractTest {

    private static final List<Mirror> MIRRORS = List.of(
            new Mirror(
                    ContractOcrAnalysisStatus.class,
                    ContractAnalysisStatus.class,
                    ExternalContractAnalysisStatus.class),
            new Mirror(
                    ContractOcrAnalysisStage.class, ContractAnalysisStage.class, ExternalContractAnalysisStage.class),
            new Mirror(
                    ContractOcrDecisionStatus.class,
                    ContractDecisionStatus.class,
                    ExternalContractDecisionStatus.class),
            new Mirror(
                    ContractOcrAttemptStatus.class,
                    com.landy.core.rental.contract.domain.type.ContractAttemptStatus.class,
                    null),
            new Mirror(ContractOcrFailureType.class, ContractFailureType.class, ExternalContractFailureType.class),
            new Mirror(ContractOcrJobStatus.class, ContractJobStatus.class, ExternalContractJobStatus.class),
            new Mirror(ContractOcrSourceStatus.class, ContractSourceStatus.class, ExternalContractSourceStatus.class),
            new Mirror(
                    ContractOcrStorageOperationType.class,
                    com.landy.core.rental.contract.domain.type.ContractStorageOperationType.class,
                    null),
            new Mirror(
                    ContractOcrStorageOutboxStatus.class,
                    com.landy.core.rental.contract.domain.type.ContractStorageOutboxStatus.class,
                    null),
            new Mirror(
                    ContractOcrStoredDocumentStatus.class,
                    ContractStoredDocumentStatus.class,
                    ExternalContractStoredDocumentStatus.class),
            new Mirror(ContractOcrContractType.class, ContractType.class, ExternalContractType.class),
            new Mirror(ContractOcrBillingTiming.class, BillingTiming.class, ExternalBillingTiming.class),
            new Mirror(ContractOcrBillingCycle.class, BillingCycle.class, ExternalBillingCycle.class),
            new Mirror(
                    ContractOcrDraftField.class,
                    null,
                    com.landy.usecases.rental.contract.application.dto.ContractDraftField.class),
            new Mirror(
                    ContractOcrWarningCode.class,
                    null,
                    com.landy.usecases.rental.contract.application.dto.ContractWarningCode.class));

    /** core에 대응 어휘가 없어 contract-ocr가 처음부터 소유하는 enum이다. */
    private static final Set<Class<?>> CONTRACT_OCR_OWNED = Set.of(
            ContractOcrAnalysisState.class, ContractOcrLegacyActionStatus.class, ContractOcrLegacyActionType.class);

    @ParameterizedTest(name = "{0}")
    @MethodSource("mirrors")
    void mirroredEnumHasTheSameConstantNamesInTheSameOrder(Mirror mirror) {
        assertThat(Stream.of(mirror.core(), mirror.usecases()).filter(type -> type != null))
                .as("대응 어휘가 하나 이상 있어야 한다")
                .isNotEmpty();
        if (mirror.core() != null) {
            assertThat(names(mirror.contractOcr()))
                    .as("core %s", mirror.core().getName())
                    .isEqualTo(names(mirror.core()));
        }
        if (mirror.usecases() != null) {
            assertThat(names(mirror.contractOcr()))
                    .as("usecases %s", mirror.usecases().getName())
                    .isEqualTo(names(mirror.usecases()));
        }
    }

    @Test
    void everyEnumInTheContractOcrTypePackageIsMirroredOrContractOcrOwned() throws IOException {
        Path typeSources = Path.of(System.getProperty("landy.repoRoot"))
                .resolve("modules/contract-ocr/src/main/java/com/landy/contractocr/domain/type");
        List<String> enumNames;
        try (Stream<Path> files = Files.list(typeSources)) {
            enumNames = files.map(path -> path.getFileName().toString())
                    .filter(name -> name.endsWith(".java"))
                    .map(name -> ContractOcrEnumVocabularyCoreContractTest.class.getPackageName() + "."
                            + name.substring(0, name.length() - ".java".length()))
                    .map(ContractOcrEnumVocabularyCoreContractTest::load)
                    .filter(Class::isEnum)
                    .map(Class::getName)
                    .toList();
        }

        assertThat(enumNames)
                .containsExactlyInAnyOrderElementsOf(
                        Stream.concat(MIRRORS.stream().map(Mirror::contractOcr), CONTRACT_OCR_OWNED.stream())
                                .map(Class::getName)
                                .toList());
    }

    private static Stream<Mirror> mirrors() {
        return MIRRORS.stream();
    }

    private static List<String> names(Class<? extends Enum<?>> type) {
        return Arrays.stream(type.getEnumConstants()).map(Enum::name).toList();
    }

    private static Class<?> load(String className) {
        try {
            return Class.forName(className);
        } catch (ClassNotFoundException exception) {
            throw new IllegalStateException(className, exception);
        }
    }

    private record Mirror(
            Class<? extends Enum<?>> contractOcr, Class<? extends Enum<?>> core, Class<? extends Enum<?>> usecases) {

        @Override
        public String toString() {
            return contractOcr.getSimpleName();
        }
    }
}

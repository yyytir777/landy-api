package com.landy.contractocr.domain.entity;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Field;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import com.landy.core.rental.contract.domain.entity.ContractCapacityGate;
import com.landy.core.rental.contract.domain.entity.ContractDocument;
import com.landy.core.rental.contract.domain.entity.ContractIdempotencyReceipt;
import com.landy.core.rental.contract.domain.entity.ContractJob;
import com.landy.core.rental.contract.domain.entity.ContractSource;
import com.landy.core.rental.contract.domain.entity.ContractStorageOutboxEvent;
import com.landy.core.rental.contract.domain.entity.ContractStoredDocument;
import com.landy.core.rental.contract.domain.entity.ContractTenantRegistrationReceipt;

/**
 * 같은 {@code contract_ocr_*} 테이블을 매핑하는 contract-ocr 엔티티와 사용자 경로(core) 엔티티의 컬럼 정의가 같은지 대조한다.
 *
 * <p>테스트 H2 스키마는 같은 테이블을 매핑한 엔티티들의 정의를 합쳐 만들고(먼저 바인딩된 정의가 이긴다), 운영은 Flyway 스키마를
 * 검증만 한다. 그래서 두 모듈이 함께 매핑하는 컬럼은 이름·nullable·length·unique·columnDefinition·precision·scale, enum 저장
 * 방식과 값 타입, 낙관적 잠금·식별자 생성 방식까지 같아야 한다. 쓰기 가능 여부(insertable·updatable)는 모듈별 소유를 나타내므로
 * 비교하지 않는다. core가 매핑하지 않는 컬럼은 다른 소유 모듈이 Flyway로 만든 컬럼이어야 하며 {@link #CONTRACT_OCR_ONLY}에 둔다.
 */
class ContractOcrEntityMappingCoreContractTest {

    /** core 엔티티가 매핑하지 않고 Flyway 스키마에만 있는 컬럼이다. 관리자 반려 사유(V72)가 해당한다. */
    private static final Map<Class<?>, Set<String>> CONTRACT_OCR_ONLY =
            Map.of(ContractOcrDocument.class, Set.of("rejection_reason"));

    static Stream<Class<?>[]> mappedTables() {
        return Stream.of(
                new Class<?>[] {ContractOcrDocument.class, ContractDocument.class},
                new Class<?>[] {ContractOcrJob.class, ContractJob.class},
                new Class<?>[] {ContractOcrSource.class, ContractSource.class},
                new Class<?>[] {ContractOcrStoredDocument.class, ContractStoredDocument.class},
                new Class<?>[] {ContractOcrStorageOutboxEvent.class, ContractStorageOutboxEvent.class},
                new Class<?>[] {ContractOcrTenantRegistrationReceipt.class, ContractTenantRegistrationReceipt.class},
                new Class<?>[] {ContractOcrIdempotencyReceipt.class, ContractIdempotencyReceipt.class},
                new Class<?>[] {ContractOcrCapacityGate.class, ContractCapacityGate.class});
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("mappedTables")
    void mapsTheSameColumnsWithTheSameDefinitionsAsCore(Class<?> contractOcr, Class<?> core) {
        assertThat(contractOcr.getAnnotation(Table.class).name())
                .isEqualTo(core.getAnnotation(Table.class).name());
        // 같은 영속성 단위에 core 엔티티와 함께 올라가므로 엔티티 이름이 겹치면 안 된다.
        assertThat(contractOcr.getAnnotation(Entity.class).name())
                .isEqualTo(contractOcr.getSimpleName())
                .isNotEqualTo(core.getSimpleName());

        Map<String, ColumnDefinition> contractOcrColumns = columns(contractOcr);
        Map<String, ColumnDefinition> coreColumns = columns(core);
        Set<String> contractOcrOnly = CONTRACT_OCR_ONLY.getOrDefault(contractOcr, Set.of());

        assertThat(contractOcrColumns.keySet())
                .as("contract-ocr가 매핑한 컬럼은 core도 매핑하거나 Flyway 전용 컬럼이어야 한다")
                .allSatisfy(name -> assertThat(coreColumns.containsKey(name) || contractOcrOnly.contains(name))
                        .as(name)
                        .isTrue());
        contractOcrColumns.forEach((name, definition) -> {
            if (coreColumns.containsKey(name)) {
                assertThat(definition)
                        .as(contractOcr.getSimpleName() + "." + name)
                        .isEqualTo(coreColumns.get(name));
            }
        });
    }

    /** 엔티티와 상위 매핑 클래스의 {@code @Column} 필드를 컬럼 이름별 DDL 정의로 모은다. */
    private static Map<String, ColumnDefinition> columns(Class<?> type) {
        Map<String, ColumnDefinition> columns = new LinkedHashMap<>();
        for (Class<?> current = type; current != null && current != Object.class; current = current.getSuperclass()) {
            for (Field field : current.getDeclaredFields()) {
                Column column = field.getAnnotation(Column.class);
                if (column != null) {
                    columns.put(column.name(), ColumnDefinition.of(field, column));
                }
            }
        }
        return columns;
    }

    /**
     * 스키마 생성·검증에 영향을 주는 정의다. 값 타입은 enum이면 저장 방식과 상수 이름 목록으로, 아니면 Java 타입으로 비교한다.
     */
    private record ColumnDefinition(
            boolean nullable,
            int length,
            boolean unique,
            String columnDefinition,
            int precision,
            int scale,
            String valueType,
            String enumerated,
            boolean id,
            String generation,
            boolean version) {

        static ColumnDefinition of(Field field, Column column) {
            Class<?> type = field.getType();
            Enumerated enumerated = field.getAnnotation(Enumerated.class);
            GeneratedValue generatedValue = field.getAnnotation(GeneratedValue.class);
            String valueType = type.isEnum()
                    ? "enum"
                            + Arrays.stream(type.getEnumConstants())
                                    .map(constant -> ((Enum<?>) constant).name())
                                    .toList()
                    : type.getName();
            return new ColumnDefinition(
                    column.nullable(),
                    column.length(),
                    column.unique(),
                    column.columnDefinition(),
                    column.precision(),
                    column.scale(),
                    valueType,
                    enumerated == null ? null : enumerated.value().name(),
                    field.isAnnotationPresent(Id.class),
                    generatedValue == null ? null : generatedValue.strategy().name(),
                    field.isAnnotationPresent(Version.class));
        }
    }
}

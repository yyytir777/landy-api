package com.landy.admin.domain.entity;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Field;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import jakarta.persistence.Column;
import jakarta.persistence.Enumerated;

import org.hibernate.annotations.ColumnDefault;
import org.hibernate.annotations.JdbcTypeCode;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import com.landy.core.maintenance.domain.entity.MaintenanceQuote;
import com.landy.core.maintenance.domain.entity.MaintenanceRequest;
import com.landy.core.maintenance.domain.entity.MaintenanceRequestPhoto;

/**
 * 관리자 집수리 엔티티가 사용자 경로 엔티티와 함께 매핑하는 컬럼을 같은 정의로 두는지 대조한다.
 *
 * <p>같은 테이블을 매핑하는 엔티티들이 테스트 H2 스키마를 합쳐 만들고 운영은 스키마를 검증만 하므로, nullable·length·컬럼 타입 지정·
 * JSON 매핑·enum 저장 방식과 상수 집합이 갈라지면 안 된다. 쓰기 가능 여부는 모듈마다 다르므로 비교하지 않는다. 관리자만 매핑하는
 * 컬럼은 이름을 명시해 두고 실제 스키마와의 일치는 PostgreSQL 검증 테스트가 확인한다.
 */
class AdminMaintenanceMappingCoreContractTest {

    static List<Object[]> pairs() {
        return List.of(
                new Object[] {
                    AdminMaintenanceRequestOperation.class,
                    MaintenanceRequest.class,
                    Set.of("processing_closes_at", "processing_updated_by_user_id")
                },
                new Object[] {
                    AdminMaintenanceQuoteOperation.class,
                    MaintenanceQuote.class,
                    Set.of(
                            "processing_closes_at",
                            "processing_updated_by_user_id",
                            "sent_by_user_id",
                            "delivery_channel",
                            "recorded_by_user_id",
                            "entry_source",
                            "operator_note")
                },
                new Object[] {AdminMaintenancePhoto.class, MaintenanceRequestPhoto.class, Set.of()});
    }

    @ParameterizedTest
    @MethodSource("pairs")
    void sharedColumnsKeepTheUserPathDefinitions(Class<?> admin, Class<?> core, Set<String> adminOnlyColumns) {
        Map<String, String> adminColumns = definitions(admin);
        Map<String, String> coreColumns = definitions(core);

        assertThat(adminColumns.keySet())
                .as("관리자만 매핑하는 컬럼")
                .filteredOn(name -> !coreColumns.containsKey(name))
                .containsExactlyInAnyOrderElementsOf(adminOnlyColumns);
        adminColumns.forEach((name, definition) -> {
            if (coreColumns.containsKey(name)) {
                assertThat(definition).as("%s.%s", admin.getSimpleName(), name).isEqualTo(coreColumns.get(name));
            }
        });
    }

    /** 상위 클래스를 포함한 컬럼 이름별 정의다. 쓰기 가능 여부(insertable·updatable)는 제외한다. */
    private static Map<String, String> definitions(Class<?> type) {
        Map<String, String> definitions = new LinkedHashMap<>();
        for (Class<?> current = type; current != Object.class; current = current.getSuperclass()) {
            for (Field field : current.getDeclaredFields()) {
                Column column = field.getAnnotation(Column.class);
                if (column == null) continue;
                definitions.putIfAbsent(column.name(), definition(field, column));
            }
        }
        return definitions;
    }

    private static String definition(Field field, Column column) {
        Enumerated enumerated = field.getAnnotation(Enumerated.class);
        JdbcTypeCode jdbcType = field.getAnnotation(JdbcTypeCode.class);
        ColumnDefault columnDefault = field.getAnnotation(ColumnDefault.class);
        String javaType = field.getType().isEnum()
                ? "enum" + Arrays.toString(field.getType().getEnumConstants())
                : field.getGenericType().getTypeName();
        return "type=" + javaType
                + " nullable=" + column.nullable()
                + " length=" + column.length()
                + " unique=" + column.unique()
                + " precision=" + column.precision()
                + " scale=" + column.scale()
                + " columnDefinition=" + column.columnDefinition()
                + " enumerated=" + (enumerated == null ? null : enumerated.value())
                + " jdbcType=" + (jdbcType == null ? null : jdbcType.value())
                + " default=" + (columnDefault == null ? null : columnDefault.value());
    }
}

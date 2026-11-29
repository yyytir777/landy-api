package com.landy.admin.domain.entity;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Field;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import org.hibernate.annotations.ColumnDefault;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import com.landy.core.rental.expense.domain.entity.Expense;
import com.landy.core.rental.expense.domain.entity.ExpenseException;
import com.landy.core.rental.payment.domain.entity.Payment;
import com.landy.core.rental.property.domain.entity.Property;
import com.landy.core.rental.room.domain.entity.Room;
import com.landy.core.rental.tenant.domain.entity.Tenant;
import com.landy.core.rental.tenant.domain.entity.TenantBillingPolicy;

/**
 * 관리자 임대 엔티티가 같은 테이블의 core 엔티티와 같은 컬럼 정의를 쓰는지 대조한다.
 *
 * <p>두 매핑이 테스트 H2 스키마(create-drop)를 함께 만들고 운영은 스키마를 검증만 하므로, 관리자가 매핑한 컬럼의 이름·nullable·
 * 길이·enum 저장 방식·DB 기본값·ID 생성 전략이 core와 같아야 한다. 관리자가 행을 만드는 테이블은 core가 매핑한 컬럼을 모두
 * 매핑해야 하고, 일부만 고치는 테이블(지출)은 매핑한 컬럼만 대조한다. 쓰기 허용(insertable·updatable)은 모듈별로 다르게 둔다.
 */
class AdminRentalMappingCoreContractTest {

    static Stream<Mapping> mappings() {
        return Stream.of(
                new Mapping(AdminProperty.class, Property.class, true),
                new Mapping(AdminRoom.class, Room.class, true),
                new Mapping(AdminTenant.class, Tenant.class, true),
                new Mapping(AdminTenantBillingPolicy.class, TenantBillingPolicy.class, true),
                new Mapping(AdminPayment.class, Payment.class, true),
                new Mapping(AdminExpense.class, Expense.class, false),
                new Mapping(AdminExpenseException.class, ExpenseException.class, false));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("mappings")
    void mapsTheSameTableWithTheSameColumnDefinitions(Mapping mapping) {
        assertThat(mapping.admin().getAnnotation(Table.class).name())
                .isEqualTo(mapping.core().getAnnotation(Table.class).name());
        assertThat(mapping.admin().getAnnotation(Entity.class).name())
                .as("통합 실행에서 core 엔티티 이름과 겹치지 않는다")
                .isEqualTo(mapping.admin().getSimpleName());

        Map<String, String> adminColumns = columns(mapping.admin());
        Map<String, String> coreColumns = columns(mapping.core());
        if (mapping.allColumns()) {
            assertThat(adminColumns).isEqualTo(coreColumns);
        } else {
            assertThat(coreColumns).containsAllEntriesOf(adminColumns);
            assertThat(adminColumns).containsKeys("created_at", "updated_at", "deleted_at");
        }
    }

    /** 컬럼 이름별 DDL에 영향을 주는 정의다. 상속한 감사 컬럼도 포함한다. */
    private static Map<String, String> columns(Class<?> type) {
        Map<String, String> columns = new LinkedHashMap<>();
        for (Class<?> current = type; current != Object.class; current = current.getSuperclass()) {
            for (Field field : current.getDeclaredFields()) {
                Column column = field.getAnnotation(Column.class);
                if (column == null) {
                    continue;
                }
                columns.put(column.name(), definition(field, column));
            }
        }
        return columns;
    }

    private static String definition(Field field, Column column) {
        Enumerated enumerated = field.getAnnotation(Enumerated.class);
        ColumnDefault columnDefault = field.getAnnotation(ColumnDefault.class);
        GeneratedValue generatedValue = field.getAnnotation(GeneratedValue.class);
        return String.join(
                ",",
                List.of(
                        "type="
                                + (field.getType().isEnum()
                                        ? "enum"
                                        : field.getType().getName()),
                        "nullable=" + column.nullable(),
                        "unique=" + column.unique(),
                        "length=" + column.length(),
                        "precision=" + column.precision(),
                        "scale=" + column.scale(),
                        "definition=" + column.columnDefinition(),
                        "enumerated=" + (enumerated == null ? "-" : enumerated.value()),
                        "default=" + (columnDefault == null ? "-" : columnDefault.value()),
                        "id=" + field.isAnnotationPresent(Id.class),
                        "generated=" + (generatedValue == null ? "-" : generatedValue.strategy())));
    }

    record Mapping(Class<?> admin, Class<?> core, boolean allColumns) {

        @Override
        public String toString() {
            return admin.getSimpleName();
        }
    }
}

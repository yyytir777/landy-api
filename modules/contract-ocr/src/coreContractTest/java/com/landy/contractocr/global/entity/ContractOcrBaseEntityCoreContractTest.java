package com.landy.contractocr.global.entity;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Field;
import java.util.LinkedHashMap;
import java.util.Map;

import jakarta.persistence.Column;

import org.junit.jupiter.api.Test;

import com.landy.core.global.entity.BaseEntity;

/**
 * contract-ocr 기반 엔티티는 core {@code BaseEntity}와 같은 감사 컬럼을 같은 정의로 매핑한다.
 *
 * <p>같은 테이블을 매핑하는 엔티티들이 테스트 H2 스키마를 함께 만들고 운영은 스키마를 검증만 하므로 정의가 갈라지면 안 된다.
 * 로직은 공유하지 않으므로 core 정의가 바뀌면 이 데이터 계약 검증이 먼저 알린다.
 */
class ContractOcrBaseEntityCoreContractTest {

    @Test
    void mapsTheSameAuditColumnsAsCoreBaseEntity() {
        Map<String, Column> contractOcrColumns = columns(ContractOcrBaseEntity.class);

        assertThat(contractOcrColumns).hasSize(3).isEqualTo(columns(BaseEntity.class));
    }

    /** 필드 이름·타입별 {@code @Column} 정의. 애너테이션은 모든 속성 값이 같아야 같다. */
    private static Map<String, Column> columns(Class<?> type) {
        Map<String, Column> columns = new LinkedHashMap<>();
        for (Field field : type.getDeclaredFields()) {
            Column column = field.getAnnotation(Column.class);
            if (column != null) {
                columns.put(field.getName() + ":" + field.getType().getName(), column);
            }
        }
        return columns;
    }
}

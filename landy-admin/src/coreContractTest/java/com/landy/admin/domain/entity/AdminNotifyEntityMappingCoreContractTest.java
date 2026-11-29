package com.landy.admin.domain.entity;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Field;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Stream;

import jakarta.persistence.Column;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import com.landy.core.notification.domain.entity.FcmToken;
import com.landy.core.notification.domain.entity.Notification;
import com.landy.core.notification.domain.entity.NotificationOutboxEvent;
import com.landy.core.rental.alimtalk.domain.entity.Alimtalk;
import com.landy.core.rental.alimtalk.domain.entity.AlimtalkOutboxEvent;
import com.landy.core.rental.alimtalk.domain.entity.AlimtalkTemplate;

/**
 * 관리자 알림·알림톡 엔티티가 같은 테이블을 매핑하는 core 엔티티와 같은 컬럼을 같은 정의로 매핑하는지 대조한다.
 *
 * <p>테스트 H2 스키마는 두 매핑을 합쳐 만들고 운영은 스키마를 검증만 하므로, 길이·nullability·컬럼 타입·enum 저장 방식이
 * 갈라지면 한쪽이 쓴 값을 다른 쪽이 읽지 못한다. 쓰기 가능 여부(insertable·updatable)는 모듈마다 다를 수 있어 비교하지 않는다.
 * 관리자가 행을 만드는 알림·outbox 엔티티는 core가 매핑한 컬럼을 빠짐없이 매핑해야 같은 INSERT가 되므로 컬럼 집합도 같게 둔다.
 */
class AdminNotifyEntityMappingCoreContractTest {

    static Stream<Arguments> sameTables() {
        return Stream.of(
                Arguments.of(AdminNotification.class, Notification.class),
                Arguments.of(AdminNotificationOutbox.class, NotificationOutboxEvent.class),
                Arguments.of(AdminFcmToken.class, FcmToken.class),
                Arguments.of(AdminAlimtalk.class, Alimtalk.class),
                Arguments.of(AdminAlimtalkOutbox.class, AlimtalkOutboxEvent.class),
                Arguments.of(AdminAlimtalkTemplate.class, AlimtalkTemplate.class));
    }

    @ParameterizedTest
    @MethodSource("sameTables")
    void mapsTheSameColumnsWithTheSameDefinitions(Class<?> admin, Class<?> core) {
        assertThat(admin.getAnnotation(Table.class).name())
                .isEqualTo(core.getAnnotation(Table.class).name());

        Map<String, String> adminColumns = columns(admin);
        Map<String, String> coreColumns = columns(core);
        assertThat(adminColumns.keySet()).containsExactlyInAnyOrderElementsOf(coreColumns.keySet());
        adminColumns.forEach((name, definition) ->
                assertThat(definition).as("%s.%s", admin.getSimpleName(), name).isEqualTo(coreColumns.get(name)));
    }

    /** 컬럼 이름별 스키마에 영향을 주는 정의(길이·nullability·유일성·컬럼 타입·enum 저장 방식·Java 타입 이름 계열)다. */
    private static Map<String, String> columns(Class<?> type) {
        Map<String, String> columns = new TreeMap<>();
        for (Field field : type.getDeclaredFields()) {
            Column column = field.getAnnotation(Column.class);
            if (column == null) {
                continue;
            }
            Enumerated enumerated = field.getAnnotation(Enumerated.class);
            String javaType =
                    field.getType().isEnum() ? "enum" : field.getType().getName();
            columns.put(
                    column.name(),
                    "nullable=" + column.nullable() + ", length=" + column.length() + ", unique=" + column.unique()
                            + ", columnDefinition=" + column.columnDefinition() + ", enumerated="
                            + (enumerated == null ? null : enumerated.value()) + ", type=" + javaType);
        }
        return columns;
    }
}

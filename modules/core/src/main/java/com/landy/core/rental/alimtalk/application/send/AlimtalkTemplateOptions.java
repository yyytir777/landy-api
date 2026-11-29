package com.landy.core.rental.alimtalk.application.send;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 승인된 공통 버튼·바로연결의 JSON 값을 요청마다 불변 사본으로 보존한다. */
public final class AlimtalkTemplateOptions {

    private AlimtalkTemplateOptions() {}

    public static Map<String, Object> copyOf(Map<String, Object> values) {
        Map<String, Object> result = new LinkedHashMap<>();
        values.forEach((key, value) -> result.put(key, copy(value)));
        return Collections.unmodifiableMap(result);
    }

    private static Object copy(Object value) {
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> result = new LinkedHashMap<>();
            map.forEach((key, item) -> {
                if (!(key instanceof String text)) throw new IllegalArgumentException("Invalid template option key");
                result.put(text, copy(item));
            });
            return Collections.unmodifiableMap(result);
        }
        if (value instanceof List<?> list) {
            List<Object> result = new ArrayList<>();
            list.forEach(item -> result.add(copy(item)));
            return Collections.unmodifiableList(result);
        }
        if (value == null || value instanceof String || value instanceof Number || value instanceof Boolean)
            return value;
        throw new IllegalArgumentException("Invalid template option value");
    }
}

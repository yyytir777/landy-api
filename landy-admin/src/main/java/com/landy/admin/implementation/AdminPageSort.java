package com.landy.admin.implementation;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;

import com.landy.admin.global.exception.AdminErrorCode;
import com.landy.admin.global.exception.AdminException;

/** 관리자 목록의 허용된 전체 정렬·고유키 보조 정렬·페이지 상한과 SQL 컬럼 변환을 공유한다. */
public final class AdminPageSort {

    private static final int MAX_PAGE_SIZE = 100;

    private AdminPageSort() {}

    /** 입력 정렬을 검증하고, 같은 값의 행은 첫 정렬 방향과 같은 고유키 순서로 페이지를 나눈다. */
    public static Pageable normalize(Pageable requested, Sort fallback, Set<String> allowedProperties) {
        Sort selected = requested.getSort().isSorted() ? requested.getSort() : fallback;
        ArrayList<Sort.Order> orders = new ArrayList<>();
        Set<String> included = new HashSet<>();
        for (Sort.Order order : selected) {
            requireAllowed(order.getProperty(), allowedProperties);
            if (included.add(order.getProperty())) {
                orders.add(new Sort.Order(order.getDirection(), order.getProperty()));
            }
        }
        if (requested.getSort().isSorted()) {
            Sort.Direction direction = orders.getFirst().getDirection();
            for (Sort.Order order : fallback) {
                requireAllowed(order.getProperty(), allowedProperties);
                if (included.add(order.getProperty())) {
                    orders.add(new Sort.Order(direction, order.getProperty()));
                }
            }
        }
        return PageRequest.of(
                requested.getPageNumber(), Math.min(requested.getPageSize(), MAX_PAGE_SIZE), Sort.by(orders));
    }

    /** 서버가 선언한 컬럼과 enum 방향만 SQL로 확장하며 외부 정렬 이름을 식별자로 붙이지 않는다. */
    public static String orderBy(Pageable normalized, Map<String, String> columns) {
        return normalized.getSort().stream()
                .map(order -> {
                    String column = columns.get(order.getProperty());
                    if (column == null) throw AdminException.of(AdminErrorCode.QUERY_PARAM_INVALID);
                    return column + " " + order.getDirection().name();
                })
                .collect(Collectors.joining(", "));
    }

    /** 목록이 공개한 정렬 필드 이외의 입력은 저장소 조회 전에 요청 오류로 처리한다. */
    private static void requireAllowed(String property, Set<String> allowedProperties) {
        if (!allowedProperties.contains(property)) throw AdminException.of(AdminErrorCode.QUERY_PARAM_INVALID);
    }
}

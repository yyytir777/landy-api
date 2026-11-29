package com.landy.web.global.presentation.paging;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.stream.Stream;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.core.MethodParameter;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.data.web.PageableHandlerMethodArgumentResolver;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.ServletWebRequest;

/** 사용자 API에서 제거한 Spring Data resolver의 실제 HTTP 페이지 해석을 호환성 기준으로 삼는다. */
class PaginationArgumentResolverCompatibilityTest {

    @ParameterizedTest(name = "{0}, defaultSize={1}")
    @MethodSource("requests")
    void preservesSpringPageAndSizeHandling(QueryCase queryCase, int defaultSize) throws Exception {
        var request = new MockHttpServletRequest();
        addParameter(request, "page", queryCase.pages());
        addParameter(request, "size", queryCase.sizes());
        addParameter(request, "sort", queryCase.sorts());
        var webRequest = new ServletWebRequest(request);

        var legacyResolver = new PageableHandlerMethodArgumentResolver();
        legacyResolver.setOneIndexedParameters(true);
        var legacyParameter = parameter("legacy" + defaultSize, Pageable.class);
        var currentParameter = parameter("current" + defaultSize, PaginationRequest.class);
        var currentResolver = new PaginationArgumentResolver();
        assertThat(legacyResolver.supportsParameter(legacyParameter)).isTrue();
        assertThat(currentResolver.supportsParameter(currentParameter)).isTrue();

        Pageable legacy = legacyResolver.resolveArgument(legacyParameter, null, webRequest, null);
        var current = (PaginationRequest) currentResolver.resolveArgument(currentParameter, null, webRequest, null);

        // 실제 Spring 결과와 명시적인 기대값을 함께 확인해 fixture의 기본값 설정 오류도 감지한다.
        int expectedSize = queryCase.expectedSize() == -1 ? defaultSize : queryCase.expectedSize();
        assertThat(legacy.getPageNumber()).isEqualTo(queryCase.expectedPageIndex());
        assertThat(legacy.getPageSize()).isEqualTo(expectedSize);
        assertThat(current.pageIndex()).isEqualTo(legacy.getPageNumber());
        assertThat(current.size()).isEqualTo(legacy.getPageSize());
        assertThat(current.toQuery().pageIndex()).isEqualTo(legacy.getPageNumber());
        assertThat(current.toQuery().size()).isEqualTo(legacy.getPageSize());
        assertThat(current.toQuery().offset()).isEqualTo(legacy.getOffset());
        // sort는 고정 정렬을 쓰는 유스케이스의 입력에서 제외하며, 페이지와 크기에는 영향을 주지 않는다.
    }

    private static Stream<Arguments> requests() {
        return Stream.of(
                        query("missing parameters", null, null, 0, -1),
                        query("first page", "1", "10", 0, 10),
                        query("second page", "2", "15", 1, 15),
                        query("zero page", "0", null, 0, -1),
                        query("negative page", "-3", null, 0, -1),
                        query("maximum integer page", "2147483647", "2000", 2147483646, 2000),
                        query(
                                "minimum integer page preserves legacy subtraction overflow",
                                "-2147483648",
                                "2000",
                                Integer.MAX_VALUE,
                                2000),
                        query("minimum integer plus one page", "-2147483647", null, 0, -1),
                        query("page exceeds integer maximum", "2147483648", null, 0, -1),
                        query("page below integer minimum", "-2147483649", null, 0, -1),
                        query("page exceeds long maximum", "9223372036854775808", null, 0, -1),
                        query("explicit positive signs", "+2", "+25", 1, 25),
                        query("leading zeroes", "0002", "0025", 1, 25),
                        query("unicode decimal digits", "２", "２５", 1, 25),
                        query("empty values", "", "", 0, -1),
                        query("whitespace only", " \t\n", " \t\n", 0, -1),
                        query("leading whitespace is not trimmed", " 2", " 25", 0, -1),
                        query("trailing whitespace is not trimmed", "2 ", "25 ", 0, -1),
                        query("decimal values", "2.0", "25.0", 0, -1),
                        query("nonnumeric values", "invalid", "invalid", 0, -1),
                        query("comma separated values", "2,3", "25,30", 0, -1),
                        query("invalid page keeps valid size", "invalid", "25", 0, 25),
                        query("valid page keeps size fallback", "2", "invalid", 1, -1),
                        query("missing page keeps valid size", null, "25", 0, 25),
                        query("valid page keeps missing size fallback", "2", null, 1, -1),
                        query("minimum size", "2", "1", 1, 1),
                        query("zero size uses annotation default", "2", "0", 1, -1),
                        query("negative size uses annotation default", "2", "-1", 1, -1),
                        query("minimum integer size uses annotation default", "2", "-2147483648", 1, -1),
                        query("size at maximum", "2", "2000", 1, 2000),
                        query("size above maximum is clamped", "2", "2001", 1, 2000),
                        query("maximum integer size is clamped", "2", "2147483647", 1, 2000),
                        query("overflowing size uses default rather than clamp", "2", "2147483648", 1, -1),
                        query("underflowing size uses default", "2", "-2147483649", 1, -1),
                        new QueryCase(
                                "duplicate parameters use first values",
                                new String[] {"2", "3"},
                                new String[] {"25", "30"},
                                new String[0],
                                1,
                                25),
                        new QueryCase(
                                "duplicate valid first values ignore malformed later values",
                                new String[] {"2", "invalid"},
                                new String[] {"25", "invalid"},
                                new String[0],
                                1,
                                25),
                        new QueryCase(
                                "duplicate malformed first values use fallback",
                                new String[] {"invalid", "2"},
                                new String[] {"invalid", "25"},
                                new String[0],
                                0,
                                -1),
                        new QueryCase(
                                "duplicate empty first values use fallback",
                                new String[] {"", "2"},
                                new String[] {"", "25"},
                                new String[0],
                                0,
                                -1),
                        new QueryCase(
                                "duplicate oversized first size is clamped",
                                new String[] {"2"},
                                new String[] {"2001", "25"},
                                new String[0],
                                1,
                                2000),
                        new QueryCase(
                                "sort without pagination",
                                new String[0],
                                new String[0],
                                new String[] {"createdAt,desc"},
                                0,
                                -1),
                        new QueryCase(
                                "sort does not change pagination",
                                new String[] {"2"},
                                new String[] {"25"},
                                new String[] {"createdAt,desc", "id,asc"},
                                1,
                                25),
                        new QueryCase(
                                "malformed and empty sort do not change pagination",
                                new String[] {"2"},
                                new String[] {"25"},
                                new String[] {"", "createdAt,invalid"},
                                1,
                                25))
                .flatMap(query -> Stream.of(10, 20).map(defaultSize -> Arguments.of(query, defaultSize)));
    }

    private static QueryCase query(String name, String page, String size, int expectedPageIndex, int expectedSize) {
        return new QueryCase(name, values(page), values(size), new String[0], expectedPageIndex, expectedSize);
    }

    private static String[] values(String value) {
        return value == null ? new String[0] : new String[] {value};
    }

    private static void addParameter(MockHttpServletRequest request, String name, String[] values) {
        if (values.length > 0) {
            request.addParameter(name, values);
        }
    }

    private static MethodParameter parameter(String method, Class<?> type) throws NoSuchMethodException {
        return new MethodParameter(Endpoints.class.getDeclaredMethod(method, type), 0);
    }

    private record QueryCase(
            String name, String[] pages, String[] sizes, String[] sorts, int expectedPageIndex, int expectedSize) {

        @Override
        public String toString() {
            return name;
        }
    }

    private static class Endpoints {

        void legacy10(@PageableDefault Pageable pageable) {}

        void legacy20(@PageableDefault(size = 20) Pageable pageable) {}

        void current10(@Pagination PaginationRequest pagination) {}

        void current20(@Pagination(defaultSize = 20) PaginationRequest pagination) {}
    }
}

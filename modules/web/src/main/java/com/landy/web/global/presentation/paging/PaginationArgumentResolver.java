package com.landy.web.global.presentation.paging;

import org.springframework.core.MethodParameter;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;

/** 기존 사용자 API의 입력 보정 규칙을 유지하면서 Spring Data 없이 HTTP 페이징을 해석한다. */
public class PaginationArgumentResolver implements HandlerMethodArgumentResolver {

    private static final int MAX_RESOLVED_SIZE = 2000;

    @Override
    public boolean supportsParameter(MethodParameter parameter) {
        return parameter.getParameterType() == PaginationRequest.class
                && parameter.hasParameterAnnotation(Pagination.class);
    }

    @Override
    public PaginationRequest resolveArgument(
            MethodParameter parameter,
            ModelAndViewContainer container,
            NativeWebRequest request,
            WebDataBinderFactory binderFactory) {
        int defaultSize = parameter.getParameterAnnotation(Pagination.class).defaultSize();
        if (defaultSize < 1) {
            throw new IllegalStateException("Pagination defaultSize must be positive");
        }
        // getParameter는 중복 입력 중 첫 값만 사용한다. 지출 API의 별도 중복/빈 값 검증은 유지한다.
        int pageIndex = parse(request.getParameter("page"), true);
        int size = parse(request.getParameter("size"), false);
        return new PaginationRequest(pageIndex, Math.min(size < 1 ? defaultSize : size, MAX_RESOLVED_SIZE));
    }

    private int parse(String value, boolean oneIndexed) {
        try {
            // trim하지 않는 파싱과 int 뺄셈까지 기존 resolver와 동일하게 유지한다.
            // Integer.MIN_VALUE의 page 변환도 기존 int overflow 동작을 보존한다.
            int parsed = Integer.parseInt(value) - (oneIndexed ? 1 : 0);
            return Math.max(parsed, 0);
        } catch (NumberFormatException ignored) {
            return 0;
        }
    }
}

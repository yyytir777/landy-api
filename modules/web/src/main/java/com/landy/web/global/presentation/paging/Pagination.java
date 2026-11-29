package com.landy.web.global.presentation.paging;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** HTTP 페이징 입력의 기본 크기. 조회별 최대 크기와 정렬은 업무 구현에서 결정한다. */
@Target(ElementType.PARAMETER)
@Retention(RetentionPolicy.RUNTIME)
public @interface Pagination {
    int defaultSize() default 10;
}

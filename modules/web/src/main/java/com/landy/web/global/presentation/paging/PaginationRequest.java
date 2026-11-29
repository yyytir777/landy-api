package com.landy.web.global.presentation.paging;

import com.landy.usecases.global.application.query.PageQuery;

/** 1-based HTTP 입력을 정규화한 값. application에는 프레임워크와 무관한 조회 계약을 전달한다. */
public record PaginationRequest(int pageIndex, int size) {

    public PageQuery toQuery() {
        return new PageQuery(pageIndex, size);
    }
}

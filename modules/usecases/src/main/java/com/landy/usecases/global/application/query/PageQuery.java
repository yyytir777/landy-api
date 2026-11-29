package com.landy.usecases.global.application.query;

/** 조회 기술과 무관한 0 기반 페이지 입력이다. HTTP 기본값과 1 기반 번호 변환은 진입점에서 처리한다. */
public record PageQuery(int pageIndex, int size) {

    public PageQuery {
        if (pageIndex < 0) {
            throw new IllegalArgumentException("페이지 인덱스는 0 이상이어야 합니다.");
        }
        if (size < 1) {
            throw new IllegalArgumentException("페이지 크기는 1 이상이어야 합니다.");
        }
    }

    public long offset() {
        return (long) pageIndex * size;
    }
}

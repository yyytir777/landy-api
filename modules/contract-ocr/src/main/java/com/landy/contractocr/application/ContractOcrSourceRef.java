package com.landy.contractocr.application;

/** worker 산출물 검증에 필요한 원본 한 장의 식별자와 문서 안 순서다. 정규화 페이지의 {@code pageIndex}가 이 순서와 같아야 한다. */
public record ContractOcrSourceRef(String sourceId, int sourceIndex) {}

package com.landy.contractocr.application;

import com.landy.contractocr.domain.entity.ContractOcrArtifactReference;

/** 원본 한 장이 정규화된 이미지 산출물로 변환된 결과를 가리킨다. */
public record ContractOcrNormalizedPageArtifact(
        String sourceId, int pageIndex, ContractOcrArtifactReference artifact) {}

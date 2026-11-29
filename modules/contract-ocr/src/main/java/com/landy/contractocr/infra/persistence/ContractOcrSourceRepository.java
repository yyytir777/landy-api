package com.landy.contractocr.infra.persistence;

import java.util.List;
import java.util.UUID;

import org.springframework.data.repository.Repository;

import com.landy.contractocr.domain.entity.ContractOcrSource;

/** 계약서 원본을 문서·업로드 묶음 기준으로 읽는다. 원본 행은 사용자 경로만 만들고 바꾼다. */
public interface ContractOcrSourceRepository extends Repository<ContractOcrSource, Long> {

    List<ContractOcrSource> findAllByDocumentPublicIdAndDeletedAtIsNullOrderBySourceIndexAsc(UUID documentPublicId);

    List<ContractOcrSource> findAllByJobPublicIdAndDeletedAtIsNullOrderBySourceIndexAsc(UUID jobPublicId);
}

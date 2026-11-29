package com.landy.core.rental.contract.application;

import java.util.Map;

import com.landy.usecases.rental.contract.application.readmodel.ContractJobSnapshot;
import com.landy.usecases.rental.contract.application.readmodel.ContractSourceSnapshot;

/** commit 요청의 원본 artifact를 검증하는 출력 포트다. */
public interface ContractSourceVerifier {

    /** 제출한 source/version 집합을 검증해 이후 저장이 확인된 원본만 참조하도록 한다. */
    void verifyAll(ContractJobSnapshot job, Map<String, String> versionIdsBySourceId);

    /** 업로드 성공 응답을 잃은 클라이언트를 위해 현재 원본을 검증하고 제출에 사용할 S3 버전을 복구한다. */
    String verifyUploaded(ContractSourceSnapshot source);
}

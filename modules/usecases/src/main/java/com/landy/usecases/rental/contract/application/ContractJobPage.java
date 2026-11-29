package com.landy.usecases.rental.contract.application;

import java.util.List;

import com.landy.usecases.rental.contract.application.readmodel.ContractJobSnapshot;

/**
 * 계약서 업로드 작업 목록 조회 결과와 다음 페이지 존재 여부를 담는 application record다.
 */
public record ContractJobPage(List<ContractJobSnapshot> items, boolean hasNext) {

    public ContractJobPage {
        items = List.copyOf(items);
    }
}

package com.landy.core.rental.contract.implementation;

import java.util.UUID;

import org.springframework.stereotype.Component;

/**
 * 계약서 분석 workflow에서 외부에 노출되는 UUID를 생성하는 작은 어댑터다.
 */
@Component
public class ContractIdGenerator {

    /** 업로드·문서·원본을 DB 순번과 분리된 공개 식별자로 생성할 때 사용할 UUID를 발급한다. */
    public UUID generateUuid() {
        return UUID.randomUUID();
    }
}

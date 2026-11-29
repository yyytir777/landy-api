package com.landy.contractocr.application.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * 검토된 초안 값으로 임차인을 등록하는 요청 내용이다. 등록 영수증의 payload 해시가 이 값의 JSON
 * ({@code {"values":{…},"notifyEnabled":…}})으로 계산되므로 사용자 경로(core) {@code ContractTenantRegistrationCommand}와
 * 구성 요소의 이름·순서를 같게 둔다. 바이트가 달라지면 같은 등록의 재요청이 등록 불가나 멱등 충돌로 바뀐다.
 */
public record ContractOcrRegistrationPayload(
        ContractOcrDraftValues values,
        boolean notifyEnabled,
        @JsonInclude(JsonInclude.Include.NON_DEFAULT) Boolean allowContractOverlap) {

    public ContractOcrRegistrationPayload {
        allowContractOverlap = Boolean.TRUE.equals(allowContractOverlap);
    }

    public ContractOcrRegistrationPayload(ContractOcrDraftValues values, boolean notifyEnabled) {
        this(values, notifyEnabled, false);
    }
}

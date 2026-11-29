package com.landy.core.rental.contract.application;

import com.landy.usecases.rental.contract.application.readmodel.ContractJobSnapshot;
import com.landy.usecases.rental.contract.application.readmodel.ContractSourceSnapshot;

/**
 * 업로드 descriptor를 발급할 때 필요한 job snapshot과 source snapshot을 묶는다.
 */
public record ContractUploadTarget(ContractJobSnapshot job, ContractSourceSnapshot source) {

    public static ContractUploadTarget of(ContractJobSnapshot job, ContractSourceSnapshot source) {
        return new ContractUploadTarget(job, source);
    }
}

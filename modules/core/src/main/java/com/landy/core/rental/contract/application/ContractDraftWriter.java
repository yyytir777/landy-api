package com.landy.core.rental.contract.application;

import com.landy.core.rental.contract.application.dto.ContractDraftArtifact;
import com.landy.core.rental.contract.domain.entity.ContractArtifactReference;

/** 계약서 draft artifact 저장소의 쓰기 포트다. */
public interface ContractDraftWriter {

    ContractPreparedDraftArtifact prepare(ContractDraftArtifact artifact);

    ContractArtifactReference write(String documentPrefix, int revision, ContractPreparedDraftArtifact prepared);
}

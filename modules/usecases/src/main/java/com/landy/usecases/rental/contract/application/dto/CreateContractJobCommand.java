package com.landy.usecases.rental.contract.application.dto;

import java.util.List;

/**
 * 앱의 job 생성 요청을 property와 document 목록으로 정규화한 command다.
 */
public record CreateContractJobCommand(Long propertyId, List<CreateContractDocumentCommand> documents) {

    public CreateContractJobCommand {
        documents = documents == null ? List.of() : List.copyOf(documents);
    }
}

package com.landy.usecases.rental.contract.application.dto;

import java.util.List;

/**
 * 계약서 업로드 생성 시 document 한 건과 그 source 목록을 application 계층으로 전달한다.
 */
public record CreateContractDocumentCommand(List<CreateContractSourceCommand> sources) {

    public CreateContractDocumentCommand {
        sources = sources == null ? List.of() : List.copyOf(sources);
    }
}

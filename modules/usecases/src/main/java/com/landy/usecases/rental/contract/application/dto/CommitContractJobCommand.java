package com.landy.usecases.rental.contract.application.dto;

import java.util.List;

/**
 * 업로드 완료 commit 요청에서 source별 S3 version 정보를 application 계층으로 전달한다.
 */
public record CommitContractJobCommand(List<CommitContractSourceCommand> sources) {

    public CommitContractJobCommand {
        sources = sources == null ? List.of() : List.copyOf(sources);
    }
}

package com.landy.usecases.rental.contract.application.dto;

/**
 * commit 대상 source와 앱이 업로드한 S3 object version을 묶는다.
 */
public record CommitContractSourceCommand(String sourceId, String versionId) {}

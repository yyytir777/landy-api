package com.landy.usecases.rental.contract.application.dto;

/**
 * 계약서 업로드 생성 시 업로드할 원본 source의 순서와 파일 메타데이터를 전달한다.
 */
public record CreateContractSourceCommand(
        int sourceIndex, String contentType, long contentLength, String checksumSha256) {}

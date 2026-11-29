package com.landy.usecases.rental.contract.application.dto;

/** 생성된 PDF와 core에서 결정한 다운로드 파일명을 반환한다. */
public record ContractPdfDownload(byte[] content, String filename) {}

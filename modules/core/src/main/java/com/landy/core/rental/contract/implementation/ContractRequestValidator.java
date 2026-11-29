package com.landy.core.rental.contract.implementation;

import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;
import com.landy.usecases.rental.contract.application.dto.CreateContractDocumentCommand;
import com.landy.usecases.rental.contract.application.dto.CreateContractJobCommand;
import com.landy.usecases.rental.contract.application.dto.CreateContractSourceCommand;

/** 업로드 생성 요청의 문서·원본 개수와 이미지 형식·용량·체크섬 입력 한도를 검사한다. DB와 저장소에 접근하지 않는다. */
@Component
@RequiredArgsConstructor
public class ContractRequestValidator {

    private static final int MAX_DOCUMENTS_PER_JOB = 10;
    private static final int MAX_SOURCES_PER_DOCUMENT = 6;
    private static final long MAX_SOURCE_BYTES = 20L * 1024 * 1024;

    /** 업로드 접수 전에 문서·원본 개수와 이미지 형식·용량·체크섬 입력을 제한해 지원하지 않는 업로드를 막는다. */
    public void validate(CreateContractJobCommand command) {
        if (command == null
                || command.propertyId() == null
                || command.documents().isEmpty()
                || command.documents().size() > MAX_DOCUMENTS_PER_JOB) {
            throw BusinessException.of(ErrorCode.INVALID_REQUEST);
        }
        for (CreateContractDocumentCommand document : command.documents()) {
            if (document == null
                    || document.sources().isEmpty()
                    || document.sources().size() > MAX_SOURCES_PER_DOCUMENT) {
                throw BusinessException.of(ErrorCode.INVALID_REQUEST);
            }
            for (CreateContractSourceCommand source : document.sources()) {
                if (source == null
                        || source.sourceIndex() < 0
                        || (!"image/jpeg".equals(source.contentType()) && !"image/png".equals(source.contentType()))
                        || source.contentLength() <= 0
                        || source.contentLength() > MAX_SOURCE_BYTES
                        || source.checksumSha256() == null
                        || source.checksumSha256().isBlank()) {
                    throw BusinessException.of(ErrorCode.INVALID_REQUEST);
                }
            }
        }
    }
}

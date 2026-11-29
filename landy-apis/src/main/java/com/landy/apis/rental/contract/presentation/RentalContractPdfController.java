package com.landy.apis.rental.contract.presentation;

import java.nio.charset.StandardCharsets;

import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import lombok.RequiredArgsConstructor;

import com.landy.usecases.rental.contract.application.ContractPdfDownloadUseCase;
import com.landy.web.auth.presentation.Auth;

/** 기존 임차인 정보로 작성한 계약서 파일을 반환한다. */
@RestController
@RequiredArgsConstructor
public class RentalContractPdfController {
    private final ContractPdfDownloadUseCase contractPdfDownloadUseCase;

    @GetMapping(value = "/v1/rental-contracts/{tenantId}/contract.pdf", produces = MediaType.APPLICATION_PDF_VALUE)
    public ResponseEntity<byte[]> download(@Auth Long userId, @PathVariable Long tenantId) {
        var pdf = contractPdfDownloadUseCase.download(userId, tenantId);
        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_PDF)
                .cacheControl(CacheControl.noStore())
                .header(
                        HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment()
                                .filename(pdf.filename(), StandardCharsets.UTF_8)
                                .build()
                                .toString())
                .body(pdf.content());
    }
}

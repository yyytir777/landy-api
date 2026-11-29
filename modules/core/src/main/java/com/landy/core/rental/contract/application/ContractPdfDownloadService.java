package com.landy.core.rental.contract.application;

import org.springframework.stereotype.Service;

import lombok.RequiredArgsConstructor;

import com.landy.core.rental.contract.implementation.pdf.ContractPdfDownloadManager;
import com.landy.usecases.rental.contract.application.ContractPdfDownloadUseCase;
import com.landy.usecases.rental.contract.application.dto.ContractPdfDownload;

/** 임차인 계약서 PDF 다운로드를 조립한다. */
@Service
@RequiredArgsConstructor
public class ContractPdfDownloadService implements ContractPdfDownloadUseCase {
    private final ContractPdfDownloadManager contractPdfDownloadManager;

    @Override
    public ContractPdfDownload download(Long userId, Long tenantId) {
        return contractPdfDownloadManager.download(userId, tenantId);
    }
}

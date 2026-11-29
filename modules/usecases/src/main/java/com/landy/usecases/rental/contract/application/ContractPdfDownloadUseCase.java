package com.landy.usecases.rental.contract.application;

import com.landy.usecases.rental.contract.application.dto.ContractPdfDownload;

/** 인증된 사용자의 임차인 계약을 PDF로 내려준다. */
public interface ContractPdfDownloadUseCase {
    ContractPdfDownload download(Long userId, Long tenantId);
}

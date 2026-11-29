package com.landy.core.rental.contract.implementation.pdf;

import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

import com.landy.usecases.rental.contract.application.dto.ContractPdfDownload;
import com.landy.usecases.rental.contract.application.dto.ContractPdfRequest;

/** 임차인 정보를 조회하고 계약서 PDF를 생성한다. */
@Component
@RequiredArgsConstructor
public class ContractPdfDownloadManager {
    private final ContractPdfRequestReader requestReader;
    private final ContractPdfWriter writer;

    public ContractPdfDownload download(Long userId, Long tenantId) {
        // 조회와 PDF 생성만 수행하므로 중복 요청의 추가 계산 비용은 허용한다.
        ContractPdfRequest request = requestReader.read(userId, tenantId);
        return new ContractPdfDownload(writer.generateForDownload(request), filename(request.roomName()));
    }
    /** 호실이 없으면 기본 이름을 쓰고 파일명에 쓸 수 없는 문자는 치환한다. */
    static String filename(String roomName) {
        if (roomName == null || roomName.isBlank()) return "임대차계약서.pdf";
        String room = roomName.strip().replaceAll("[\\p{Cntrl}\\\\/:*?\"<>|]", "_");
        if (room.matches("[0-9]+")) room += "호";
        return "임대차계약서-" + room + ".pdf";
    }
}

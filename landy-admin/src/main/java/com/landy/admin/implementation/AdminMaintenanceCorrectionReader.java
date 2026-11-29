package com.landy.admin.implementation;

import java.util.List;

import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Slice;
import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

import com.landy.admin.application.dto.AdminMaintenanceQuoteCorrection;
import com.landy.admin.application.dto.AdminMaintenanceQuoteCorrectionListResponse;
import com.landy.admin.domain.entity.AdminMaintenanceQuoteCorrectionHistory;
import com.landy.admin.infra.persistence.AdminMaintenanceQuoteCorrectionRepository;

@Component
@RequiredArgsConstructor
public class AdminMaintenanceCorrectionReader {

    private final AdminMaintenanceQuoteCorrectionRepository adminMaintenanceQuoteCorrectionRepository;

    /** 삭제되지 않은 견적 정정 이력을 최신 revision 순으로 제공한다. DB offset 범위를 넘는 페이지는 빈 결과로 반환한다. */
    public AdminMaintenanceQuoteCorrectionListResponse list(Long quoteId, int page, int size) {
        if (((long) page - 1) * size > Integer.MAX_VALUE)
            return new AdminMaintenanceQuoteCorrectionListResponse(List.of(), page, size, false);
        Slice<AdminMaintenanceQuoteCorrectionHistory> correctionPage =
                adminMaintenanceQuoteCorrectionRepository.findByQuoteIdAndDeletedAtIsNullOrderByRevisionDesc(
                        quoteId, PageRequest.of(page - 1, size));
        List<AdminMaintenanceQuoteCorrection> items = correctionPage.getContent().stream()
                .map(correction -> new AdminMaintenanceQuoteCorrection(
                        correction.getCorrectionId(),
                        correction.getQuoteId(),
                        correction.getRevision(),
                        correction.getReason(),
                        correction.getBeforeResponse(),
                        correction.getAfterResponse(),
                        correction.getCorrectedByUserId(),
                        correction.getCorrectedAt()))
                .toList();
        return new AdminMaintenanceQuoteCorrectionListResponse(items, page, size, correctionPage.hasNext());
    }
}

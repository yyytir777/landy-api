package com.landy.core.maintenance.application;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.core.maintenance.implementation.MaintenanceRequestManager;
import com.landy.core.maintenance.implementation.MaintenanceRequestReader;
import com.landy.usecases.maintenance.application.MaintenanceRequestUseCase;
import com.landy.usecases.maintenance.application.dto.MaintenanceComparisonResponse;
import com.landy.usecases.maintenance.application.dto.MaintenanceDraftCommand;
import com.landy.usecases.maintenance.application.dto.MaintenanceQuoteDetail;
import com.landy.usecases.maintenance.application.dto.MaintenanceRequestDetail;
import com.landy.usecases.maintenance.application.dto.MaintenanceRequestListResponse;

/** 유지보수 요청의 작성·제출·조회와 사용자 마감을 조립한다. 정기 만료는 별도 배치가 담당한다. */
@Service
@RequiredArgsConstructor
public class MaintenanceRequestService implements MaintenanceRequestUseCase {

    private final MaintenanceRequestManager maintenanceRequestManager;
    private final MaintenanceRequestReader maintenanceRequestReader;

    @Transactional
    @Override
    public Long create(Long userId, MaintenanceDraftCommand command) {
        return maintenanceRequestManager.create(userId, command);
    }

    @Transactional
    @Override
    public void replace(Long userId, Long requestId, MaintenanceDraftCommand command) {
        maintenanceRequestManager.replace(userId, requestId, command);
    }

    @Transactional
    @Override
    public void submit(Long userId, Long requestId) {
        maintenanceRequestManager.submit(userId, requestId);
    }

    @Transactional
    @Override
    public void delete(Long userId, Long requestId) {
        maintenanceRequestManager.delete(userId, requestId);
    }

    @Transactional
    @Override
    public void close(Long userId, Long requestId) {
        maintenanceRequestManager.close(userId, requestId);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    @Override
    public MaintenanceRequestDetail detail(Long userId, Long requestId) {
        return maintenanceRequestReader.detail(userId, requestId);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    @Override
    public MaintenanceComparisonResponse comparison(Long userId, Long requestId) {
        return maintenanceRequestReader.comparison(userId, requestId);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    @Override
    public MaintenanceQuoteDetail quote(Long userId, Long quoteId) {
        return maintenanceRequestReader.quote(userId, quoteId);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    @Override
    public MaintenanceRequestListResponse list(Long userId, int page, int size) {
        return maintenanceRequestReader.list(userId, page, size);
    }
}

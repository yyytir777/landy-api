package com.landy.contractocr.implementation;

import java.util.List;
import java.util.UUID;

import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import com.landy.contractocr.application.dto.ContractOcrJobResult;
import com.landy.contractocr.infra.persistence.ContractOcrJobRepository;

/**
 * job의 모든 문서 결정이 끝났을 때 기본 묶음 알림과 직접 문구의 문서별 알림·발송 outbox를 적재한다. job을 FOR UPDATE로 잠근 트랜잭션에서 알림·
 * outbox·결과 적재 표시를 함께 커밋해 동시 완료 경쟁과 프로세스 종료에도 결과가 유실되지 않게 한다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ContractOcrJobResultNotifier {

    private final ContractOcrJobRepository contractOcrJobRepository;
    private final ContractOcrJobResultRecorder contractOcrJobResultRecorder;

    /** job이 COMPLETED이고 모든 문서 결정이 REGISTERED/DISCARDED로 끝났을 때만 결과를 적재한다. */
    public boolean notifyIfSettled(UUID jobId) {
        ContractOcrJobResult result = contractOcrJobResultRecorder.recordIfSettled(jobId);
        if (result == null) {
            return false;
        }
        log.info(
                "[ContractManual] 검수 결과 알림 적재: jobId={}, registered={}, failed={}",
                jobId,
                result.registeredCount(),
                result.failedCount());
        return true;
    }

    /** 결정은 끝났지만 결과 outbox 생성 전에 중단된 job을 시작·수동 복구가 job마다 별도 트랜잭션으로 회수한다. */
    public int reconcileUnnotified(int batchSize) {
        int enqueued = 0;
        List<UUID> settledJobIds = contractOcrJobRepository.findSettledUnnotifiedJobIds(PageRequest.of(0, batchSize));
        for (UUID jobId : settledJobIds) {
            if (notifyIfSettled(jobId)) {
                enqueued++;
            }
        }
        return enqueued;
    }
}

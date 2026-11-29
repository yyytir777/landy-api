package com.landy.core.rental.contract.implementation;

import java.util.List;
import java.util.UUID;

import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import com.landy.core.rental.contract.application.dto.ContractJobResult;
import com.landy.core.rental.contract.infra.persistence.ContractJobRepository;

/**
 * job의 모든 document 결정이 끝났을 때 묶음 결과와 개별 반려 안내의 인앱 알림·발송 outbox를 회수한다.
 * job을 FOR UPDATE로 잠근 트랜잭션에서 알림·outbox·resultNotifiedAt을 함께 커밋해
 * 동시 완료 경쟁과 프로세스 종료에도 결과가 유실되지 않게 한다.
 *
 * <p>즉시 발송은 이 작업이 직접 부르지 않는다. 적재 커밋 뒤 {@code ContractResultReadyEvent} 리스너가 한 번 요청하고,
 * 그 발송이 실패하면 outbox는 다음 일일 알림 Job의 발송 Step(09:00)이 회수한다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ContractJobResultNotifier {

    private final ContractJobRepository contractJobRepository;
    private final ContractJobResultRecorder contractJobResultRecorder;

    /**
     * job이 COMPLETED이고 모든 document 결정이 REGISTERED/DISCARDED로 끝났을 때만
     * 결과를 적재한다. PENDING이 하나라도 있으면 부분 완료 결과와 마커를 남기지 않는다.
     * 결정 직후의 적재는 결정 트랜잭션이 결과 기록기로 직접 하고, 여기서는 회수만 한다.
     */
    private boolean notifyIfSettled(UUID jobId) {
        ContractJobResult result = contractJobResultRecorder.recordIfSettled(jobId);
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

    /** 결정은 끝났지만 결과 outbox 생성 전에 중단된 job을 시작·수동 복구가 회수한다. */
    public int reconcileUnnotified(int batchSize) {
        int enqueued = 0;
        // 문서 결정은 끝났지만 결과 알림을 아직 적재하지 않은 업로드를 제한된 묶음으로 찾는다.
        List<UUID> settledJobIds = contractJobRepository.findSettledUnnotifiedJobIds(PageRequest.of(0, batchSize));
        for (UUID jobId : settledJobIds) {
            if (notifyIfSettled(jobId)) {
                enqueued++;
            }
        }
        return enqueued;
    }
}

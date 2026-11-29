package com.landy.batch.rental.alimtalk.implementation;

import java.time.LocalDateTime;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.batch.rental.alimtalk.infra.batch.persistence.AlimtalkOutboxAuditRepository;

/**
 * 발송 창이 닫힌 뒤에도 끝나지 않은 알림톡이 남았는지 센다.
 *
 * <p>알림톡이 자기 상태의 판정을 소유한다. {@code READY}·{@code PENDING}이 무엇을 뜻하고 무엇이 남아 있으면
 * 안 되는지는 이 도메인만 안다. 점검 Job은 개수만 받아 보고한다.
 *
 * <p>고치지 않는다. 읽고 세기만 한다. 결과를 모르는 건의 재전송은 유료 메시지의 이중 과금이라, 조치는 운영자가
 * 공급자 콘솔을 확인한 뒤 어드민 수동 종결로 한다.
 */
@Component
@Transactional(readOnly = true)
@RequiredArgsConstructor
public class AlimtalkOutboxAudit {

    private final AlimtalkOutboxAuditRepository alimtalkOutboxAuditRepository;

    /** 기준 시각보다 오래 갱신되지 않은 READY·PENDING과 무료 횟수 예약이 남은 UNKNOWN을 유형과 무관하게 집계한다. 유료 메시지의 중복 전송을 피하도록 상태 변경이나 재발송은 하지 않는다. */
    public long countUnresolvedBefore(LocalDateTime before) {
        return alimtalkOutboxAuditRepository.countUnresolvedBefore(before);
    }
}

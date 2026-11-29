package com.landy.admin.implementation;

import java.time.Clock;
import java.time.LocalDateTime;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

import com.landy.admin.application.dto.AdminAlimtalkSummary;
import com.landy.admin.application.dto.AdminResolveAlimtalkCommand;
import com.landy.admin.domain.entity.AdminAlimtalkOutbox;
import com.landy.admin.domain.type.AdminAlimtalkStatus;
import com.landy.admin.domain.type.AdminUsageFeature;
import com.landy.admin.global.config.AdminClockConfig;
import com.landy.admin.global.exception.AdminErrorCode;
import com.landy.admin.global.exception.AdminException;
import com.landy.admin.infra.persistence.AdminAlimtalkOutboxRepository;

/** 가장 최근 발송 시도만 조건부 갱신하여 종결한다. 호출 유스케이스의 트랜잭션에 참여하며 재발송하지 않는다. */
@Component
@RequiredArgsConstructor
public class AdminAlimtalkResolutionManager {

    /** 운영자가 공급자 콘솔에서 확인한 결과로 직접 종결했다는 표시다. 공급자가 준 코드와 섞이지 않으며 값을 바꾸지 않는다. */
    private static final String MANUAL_PROVIDER_CODE = "MANUAL";

    private final AdminAlimtalkReader alimtalkReader;
    private final AdminAlimtalkOutboxRepository adminAlimtalkOutboxRepository;
    private final AdminUsageSettlement adminUsageSettlement;

    @Qualifier(AdminClockConfig.ADMIN_CLOCK) private final Clock clock;

    /**
     * 최신 READY는 실패로만, PENDING은 확인한 종결 결과로만 조건부 갱신한다. 이미 바뀐 시도는 거절하며 재발송하지 않는다.
     *
     * <p>{@code PENDING}의 접수 여부는 서버가 스스로 확정할 수 없다. 다시 보내면 이중 과금이고, 그대로 두면 미해결
     * 건수 운영 알림이 매일 반복된다. 사실을 아는 쪽은 공급자 콘솔을 볼 수 있는 사람뿐이라 여기만 사람 손을 연다.
     * 종결은 공급자 결과 기록과 같은 PENDING 한정 조건을 써서 늦게 온 공급자 결과와 서로 덮어쓰지 않는다.
     */
    public AdminAlimtalkSummary resolveUnfinished(Long alimtalkId, AdminResolveAlimtalkCommand request) {
        if (!request.status().isTerminal()) {
            // 미해결 상태로 되돌리는 요청이다. READY는 이미 제출한 건을 자동 재전송 대상으로 만든다.
            throw AdminException.of(AdminErrorCode.INVALID_REQUEST, "종결 상태는 SENT, FAILED, UNKNOWN 중 하나여야 합니다.");
        }
        Long userId = alimtalkReader.ownerId(alimtalkId);
        adminUsageSettlement.lockAccount(userId);
        AdminAlimtalkOutbox latest = alimtalkReader.latestAttempt(alimtalkId);
        Long outboxEventId = latest.getAlimtalkOutboxEventId();
        LocalDateTime now = LocalDateTime.now(clock);
        boolean resolved;
        if (latest.getStatus() == AdminAlimtalkStatus.READY && request.status() == AdminAlimtalkStatus.FAILED) {
            // 조회 뒤 리스너가 선점했으면 READY 조건부 UPDATE가 실패한다. PENDING 종결로 우회하지 않는다.
            resolved = adminAlimtalkOutboxRepository.discardReady(outboxEventId, MANUAL_PROVIDER_CODE, now) > 0;
        } else if (latest.getStatus() == AdminAlimtalkStatus.PENDING) {
            resolved = adminAlimtalkOutboxRepository.finishPending(
                            outboxEventId, request.status(), request.messageId(), MANUAL_PROVIDER_CODE, now)
                    > 0;
        } else if (latest.getStatus() == AdminAlimtalkStatus.UNKNOWN
                && (request.status() == AdminAlimtalkStatus.SENT || request.status() == AdminAlimtalkStatus.FAILED)
                && adminUsageSettlement.hasPending(userId, AdminUsageFeature.ALIMTALK, alimtalkId.toString())) {
            resolved = adminAlimtalkOutboxRepository.finishUnknown(
                            outboxEventId, request.status(), request.messageId(), MANUAL_PROVIDER_CODE, now)
                    > 0;
        } else {
            resolved = false;
        }
        if (!resolved) {
            throw AdminException.of(
                    AdminErrorCode.ALIMTALK_NOT_PENDING,
                    "제출 전 알림톡은 FAILED로, 대기 중이거나 사용량 예약이 남은 불명확 발송은 확인한 결과로 종결할 수 있습니다.");
        }
        if (request.status() == AdminAlimtalkStatus.SENT || request.status() == AdminAlimtalkStatus.FAILED) {
            adminUsageSettlement.settle(
                    userId,
                    AdminUsageFeature.ALIMTALK,
                    alimtalkId.toString(),
                    request.status() == AdminAlimtalkStatus.SENT);
        }
        // 종결 쿼리가 영속성 컨텍스트를 비우므로, 응답은 갱신된 값을 다시 읽어서 만든다.
        return alimtalkReader.refreshedSummary(alimtalkId, outboxEventId);
    }
}

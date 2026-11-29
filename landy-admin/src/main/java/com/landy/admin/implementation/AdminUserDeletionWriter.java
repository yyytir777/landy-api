package com.landy.admin.implementation;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.admin.domain.entity.AdminAppleCredential;
import com.landy.admin.domain.entity.AdminUserAccount;
import com.landy.admin.global.config.AdminClockConfig;
import com.landy.admin.global.exception.AdminErrorCode;
import com.landy.admin.global.exception.AdminException;
import com.landy.admin.infra.persistence.AdminAppleCredentialRepository;
import com.landy.admin.infra.persistence.AdminUserAccountRepository;
import com.landy.contractocr.implementation.ContractOcrUserDataEraser;

/**
 * 관리자 대행 탈퇴의 로컬 삭제를 하나의 쓰기 트랜잭션으로 수행한다. 외부 토큰 철회는 호출자가 이 트랜잭션 밖에서 먼저 시도한다.
 *
 * <p>사용자 본인 탈퇴와 남는 데이터가 같아야 한다. 사용자 행을 먼저 잠가 토큰 발급·회전·로그아웃과 같은 user → 하위 행 잠금 순서를
 * 지키고, 탈퇴가 취소하는 업무의 무료 횟수 예약을 먼저 종결한 뒤 컨텍스트별 정리를 사용자 탈퇴와 같은 순서(계약서 문서 → 임대 →
 * 알림 → 인증 → 집수리 → 문자 → 구독 → 계약서 분석)로 명시 호출하고 계정을 마지막에 삭제 표시한다. 어느 단계든 실패하면 전체가
 * 롤백된다. 보존 대상(은행 수집 로그, 과거·등록 취소 피드백, 집수리 업체 원장, purge 작업, 사용량 원장과 종결한 예약, 구독 UUID·멱등
 * 근거, 사용자 행의 가입 정보·탈퇴 의견·재가입 판정용 전화번호)은 건드리지 않는다.
 */
@Component
@RequiredArgsConstructor
public class AdminUserDeletionWriter {

    private final AdminUserAccountRepository accounts;
    private final AdminAppleCredentialRepository appleCredentials;
    private final ContractOcrUserDataEraser contractUserDataEraser;
    private final AdminRentalUserDataEraser rentalUserDataEraser;
    private final AdminNotificationUserDataEraser notificationUserDataEraser;
    private final AdminAuthUserDataEraser authUserDataEraser;
    private final AdminMaintenanceUserDataEraser maintenanceUserDataEraser;
    private final AdminSmsUserDataEraser smsUserDataEraser;
    private final AdminSubscriptionUserDataEraser adminSubscriptionUserDataEraser;
    private final AdminUsageSettlement adminUsageSettlement;

    @Qualifier(AdminClockConfig.ADMIN_CLOCK) private final Clock clock;

    /** 계정과 하위 컨텍스트 데이터를 하나의 쓰기 트랜잭션에서 정리한다. */
    @Transactional
    public void delete(Long userId) {
        deleteLocalData(userId);
    }

    /**
     * Apple credential을 확보한 뒤 로컬 정리와 credential 물리 삭제를 함께 커밋한다. 철회 시도 뒤 credential이 사라졌으면 철회 실패로
     * 중단한다. 물리 삭제는 엔티티 삭제라 커밋 때 다른 변경 뒤에 나간다.
     */
    @Transactional
    public void deleteAppleUser(Long userId) {
        AdminAppleCredential credential = appleCredentials
                .findByUserIdAndDeletedAtIsNull(userId)
                .orElseThrow(() -> AdminException.of(AdminErrorCode.APPLE_TOKEN_REVOCATION_FAILED));
        deleteLocalData(userId);
        appleCredentials.delete(credential);
    }

    private void deleteLocalData(Long userId) {
        // 발급·회전·로그아웃과 같은 user -> token 잠금 순서를 유지한다.
        AdminUserAccount account =
                accounts.lockActive(userId).orElseThrow(() -> AdminException.of(AdminErrorCode.USER_NOT_FOUND));
        // 탈퇴가 취소하는 업무의 무료 횟수 예약은 업무 행을 삭제 표시하기 전에 사용자 탈퇴와 같은 규칙으로 종결한다.
        adminUsageSettlement.settleForWithdrawal(userId);
        // 계약서 문서 정리가 진행 중 callback과의 잠금 fence라 가장 먼저 실행한다.
        contractUserDataEraser.eraseDocuments(userId);
        rentalUserDataEraser.eraseForUser(userId);
        List<Long> deviceTokenIds = notificationUserDataEraser.eraseForUser(userId);
        authUserDataEraser.eraseForUser(userId);
        maintenanceUserDataEraser.eraseForUser(userId);
        smsUserDataEraser.eraseForUser(userId);
        adminSubscriptionUserDataEraser.eraseForUser(userId);
        // 분석 개인정보는 문서 정리 뒤 마지막에 지운다.
        contractUserDataEraser.eraseAnalyses(userId);
        notificationUserDataEraser.purgeDeviceTokens(deviceTokenIds);
        // 하위 컨텍스트 정리가 모두 성공한 뒤 계정을 마지막으로 비활성화한다. 바뀐 컬럼만 커밋 때 쓴다.
        account.markDeleted(LocalDateTime.now(clock));
    }
}

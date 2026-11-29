package com.landy.core.rental.implementation;

import java.time.Clock;
import java.time.LocalDateTime;

import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

import com.landy.core.global.account.UserDataLifecycle;
import com.landy.core.rental.alimtalk.domain.type.AlimtalkStatus;
import com.landy.core.rental.alimtalk.infra.persistence.AlimtalkOutboxEventRepository;
import com.landy.core.usage.domain.type.UsageFeature;
import com.landy.core.usage.implementation.UsageAllowanceManager;

@Component
@Order(20)
@RequiredArgsConstructor
public class RentalUserDataLifecycle implements UserDataLifecycle {

    private final JdbcTemplate jdbcTemplate;
    private final AlimtalkOutboxEventRepository alimtalkOutboxEventRepository;
    private final UsageAllowanceManager usageAllowanceManager;
    private final Clock clock;

    /** 탈퇴 처리에서 임대 업무 데이터 정리 단계를 구분하는 컨텍스트 이름을 제공한다. */
    @Override
    public String context() {
        return "rental";
    }

    /** 탈퇴자의 청구·납부·지출과 간접 소유 예외·발송 기록을 같은 감사 시각으로 삭제 표시한 뒤 계약·호실·건물을 정리한다. */
    @Override
    public void deleteForUser(Long userId) {
        LocalDateTime deletedAt = LocalDateTime.now(clock);
        softDeleteBillingPolicies(userId, deletedAt);
        softDelete("payments", userId, deletedAt);
        softDelete("expenses", userId, deletedAt);
        // 예외는 최초 규칙을 통해 간접 소유된다. 규칙이 이미 종료·삭제됐어도 같은 사용자 데이터다.
        jdbcTemplate.update("""
                UPDATE expense_exceptions SET deleted_at = ?, updated_at = ?
                WHERE deleted_at IS NULL AND recurrence_root_id IN (
                    SELECT expense_id FROM expenses WHERE user_id = ? AND is_recurring = true
                )
                """, deletedAt, deletedAt, userId);
        settleOpenAlimtalkReservations(userId);
        // 개인정보가 없는 접수 이력이라 별도 purge 없이 soft delete만 한다.
        // 발송 시도는 user_id를 들고 있지 않으므로 발송 기록을 통해 지운다.
        jdbcTemplate.update("""
                UPDATE alimtalk_outbox SET deleted_at = ?, updated_at = ?
                WHERE deleted_at IS NULL AND alimtalk_id IN (
                    SELECT alimtalk_id FROM alimtalks WHERE user_id = ?
                )
                """, deletedAt, deletedAt, userId);
        softDelete("alimtalks", userId, deletedAt);
        softDelete("room_memos", userId, deletedAt);
        softDelete("rooms", userId, deletedAt);
        softDelete("tenants", userId, deletedAt);
        softDelete("properties", userId, deletedAt);
        // 건물 삭제의 property → link 잠금 순서를 지키며, 이미 삭제된 연락처의 남은 연결도 정리한다.
        jdbcTemplate.update("""
                UPDATE management_contact_properties SET deleted_at = ?, updated_at = ?
                WHERE deleted_at IS NULL AND management_contact_id IN (
                    SELECT management_contact_id FROM management_contacts WHERE user_id = ?
                )
                """, deletedAt, deletedAt, userId);
        softDelete("management_contacts", userId, deletedAt);
    }

    /**
     * 제출 전(READY) 알림톡은 무료 횟수를 돌려주고, 제출된 뒤 결과를 기다리던 알림톡은 발송됐을 수 있으므로 소비로 종결한다.
     * 탈퇴 뒤에는 공급자 결과·배치 종료·운영자 종결이 삭제 표시된 시도에 닿지 않으므로 여기서 끝내야 재가입 계정이 남은 횟수를
     * 온전히 이어받는다. 관리자 대행 탈퇴도 같은 규칙을 복제한다.
     */
    private void settleOpenAlimtalkReservations(Long userId) {
        for (String key : usageAllowanceManager.openReservationKeys(userId, UsageFeature.ALIMTALK)) {
            usageAllowanceManager.settle(userId, UsageFeature.ALIMTALK, key, submitted(key));
        }
    }

    private boolean submitted(String resourceKey) {
        long alimtalkId;
        try {
            alimtalkId = Long.parseLong(resourceKey);
        } catch (NumberFormatException notAnAlimtalkId) {
            return false;
        }
        return alimtalkOutboxEventRepository
                .findFirstByAlimtalkIdAndDeletedAtIsNullOrderByAlimtalkOutboxEventIdDesc(alimtalkId)
                .map(attempt -> attempt.getStatus() != AlimtalkStatus.READY)
                .orElse(false);
    }

    /** 임차인에 간접 연결된 청구 정책도 탈퇴 범위에 포함해 남은 임대 데이터를 제거한다. */
    private void softDeleteBillingPolicies(Long userId, LocalDateTime deletedAt) {
        jdbcTemplate.update("""
                UPDATE tenant_billing_policies
                SET deleted_at = ?, updated_at = ?
                WHERE deleted_at IS NULL
                  AND tenant_id IN (
                      SELECT tenant_id FROM tenants WHERE user_id = ?
                  )
                """, deletedAt, deletedAt, userId);
    }

    /** 사용자에게 직접 귀속된 임대 업무 행을 같은 감사 시각으로 일괄 삭제 표시한다. 테이블명은 내부 호출에서 고정한다. */
    private void softDelete(String table, Long userId, LocalDateTime deletedAt) {
        jdbcTemplate.update(
                "UPDATE " + table + " SET deleted_at = ?, updated_at = ?" + " WHERE user_id = ? AND deleted_at IS NULL",
                deletedAt,
                deletedAt,
                userId);
    }
}

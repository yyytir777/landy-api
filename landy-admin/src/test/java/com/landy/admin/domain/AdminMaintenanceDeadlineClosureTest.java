package com.landy.admin.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDateTime;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.test.util.ReflectionTestUtils;

import com.landy.admin.domain.entity.AdminMaintenanceQuoteOperation;
import com.landy.admin.domain.entity.AdminMaintenanceRequestOperation;
import com.landy.admin.domain.type.AdminMaintenanceCloseReason;
import com.landy.admin.domain.type.AdminMaintenanceProcessingStatus;
import com.landy.admin.domain.type.AdminMaintenanceQuoteStatus;
import com.landy.admin.domain.type.AdminMaintenanceRequestStatus;
import com.landy.admin.domain.vo.MaintenanceProcessingUpdate;
import com.landy.admin.fixture.AdminMaintenanceOperationFixture;
import com.landy.admin.global.exception.AdminErrorCode;
import com.landy.admin.global.exception.AdminException;

/**
 * 운영 기록 전에 기한 종료를 저장 상태에 맞추는 관리자 전이가 남기는 컬럼을 고정한다. 사용자 경로와 정기 만료도 같은 행을 마감하고
 * 사용자 앱이 이 컬럼을 그대로 읽으므로 값은 데이터 계약이다. 사용자 경로가 이 행을 어떻게 읽는지는 coreContractTest가 확인한다.
 */
class AdminMaintenanceDeadlineClosureTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 9, 17, 14, 0);

    @Test
    void deadlineClosureClosesAtThePlannedCutoffAndClearsEveryProcessingColumn() {
        AdminMaintenanceRequestOperation request = delayedCollectingRequest();

        request.closeAtDeadline(NOW.plusDays(3).plusMinutes(5));

        assertThat(request.getStatus()).isEqualTo(AdminMaintenanceRequestStatus.CLOSED);
        assertThat(request.getCloseReason()).isEqualTo(AdminMaintenanceCloseReason.DEADLINE);
        assertThat(request.getClosedAt()).isEqualTo(NOW.plusDays(3));
        assertThat(request.getClosesAt()).isEqualTo(NOW.plusDays(3));
        assertThat(request.getProcessingStatus()).isNull();
        assertThat(request.getProcessingReason()).isNull();
        assertThat(request.getProcessingUpdatedAt()).isNull();
        // 사용자 마감과 달리 관리자 처리 입력 기한·기록자도 함께 지운다.
        assertThat(request.getProcessingClosesAt()).isNull();
        assertThat(request.getProcessingUpdatedByUserId()).isNull();
    }

    @Test
    void deadlineClosureKeepsAnEarlierClosureUntouched() {
        AdminMaintenanceRequestOperation request = AdminMaintenanceOperationFixture.closedByUser(
                delayedCollectingRequest(), AdminMaintenanceCloseReason.MANUAL, NOW.plusHours(1));

        request.closeAtDeadline(NOW.plusDays(4));

        assertThat(request.getStatus()).isEqualTo(AdminMaintenanceRequestStatus.CLOSED);
        assertThat(request.getCloseReason()).isEqualTo(AdminMaintenanceCloseReason.MANUAL);
        assertThat(request.getClosedAt()).isEqualTo(NOW.plusHours(1));
        assertThat(request.getClosesAt()).isEqualTo(NOW.plusDays(3));
        assertThat(request.getProcessingClosesAt()).isEqualTo(NOW.plusDays(3));
        assertThat(request.getProcessingUpdatedByUserId()).isEqualTo(70L);
    }

    @Test
    void deadlineClosureBeforeTheCutoffConflictsWithoutChangingTheRow() {
        AdminMaintenanceRequestOperation request = delayedCollectingRequest();

        assertThatThrownBy(() -> request.closeAtDeadline(NOW.plusDays(2)))
                .isInstanceOfSatisfying(
                        AdminException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(AdminErrorCode.MAINTENANCE_STATE_CONFLICT));
        assertThat(request.getStatus()).isEqualTo(AdminMaintenanceRequestStatus.COLLECTING);
        assertThat(request.getCloseReason()).isNull();
        assertThat(request.getClosedAt()).isNull();
        assertThat(request.getProcessingStatus()).isEqualTo(AdminMaintenanceProcessingStatus.DELAYED);
        assertThat(request.getProcessingReason()).isEqualTo("현장 확인");
    }

    @ParameterizedTest
    @EnumSource(AdminMaintenanceCloseReason.class)
    void onlyUnansweredQuotesTakeTheClosureReasonAndLoseProcessing(AdminMaintenanceCloseReason reason) {
        for (AdminMaintenanceQuoteStatus status : AdminMaintenanceQuoteStatus.values()) {
            AdminMaintenanceQuoteOperation quote = AdminMaintenanceOperationFixture.pendingQuote(30L, 10L);
            ReflectionTestUtils.setField(quote, "status", status);
            ReflectionTestUtils.setField(quote, "processingStatus", AdminMaintenanceProcessingStatus.DELAYED);
            ReflectionTestUtils.setField(quote, "processingReason", "업체 일정 확인");
            ReflectionTestUtils.setField(quote, "processingClosesAt", NOW.plusDays(1));
            ReflectionTestUtils.setField(quote, "processingUpdatedAt", NOW);
            ReflectionTestUtils.setField(quote, "processingUpdatedByUserId", 70L);

            quote.closeUnanswered(reason);

            boolean unanswered = status == AdminMaintenanceQuoteStatus.PENDING_DISPATCH
                    || status == AdminMaintenanceQuoteStatus.WAITING;
            if (unanswered) {
                assertThat(quote.getStatus())
                        .as("견적 상태 %s", status)
                        .isEqualTo(
                                reason == AdminMaintenanceCloseReason.DEADLINE
                                        ? AdminMaintenanceQuoteStatus.EXPIRED
                                        : AdminMaintenanceQuoteStatus.CLOSED);
                assertThat(quote.getProcessingStatus()).as("견적 상태 %s", status).isNull();
                assertThat(quote.getProcessingReason()).as("견적 상태 %s", status).isNull();
                assertThat(quote.getProcessingClosesAt()).as("견적 상태 %s", status).isNull();
                assertThat(quote.getProcessingUpdatedAt())
                        .as("견적 상태 %s", status)
                        .isNull();
                assertThat(quote.getProcessingUpdatedByUserId())
                        .as("견적 상태 %s", status)
                        .isNull();
            } else {
                assertThat(quote.getStatus()).as("견적 상태 %s", status).isEqualTo(status);
                assertThat(quote.getProcessingStatus())
                        .as("견적 상태 %s", status)
                        .isEqualTo(AdminMaintenanceProcessingStatus.DELAYED);
                assertThat(quote.getProcessingReason()).as("견적 상태 %s", status).isEqualTo("업체 일정 확인");
                assertThat(quote.getProcessingUpdatedAt())
                        .as("견적 상태 %s", status)
                        .isEqualTo(NOW);
            }
        }
    }

    private AdminMaintenanceRequestOperation delayedCollectingRequest() {
        AdminMaintenanceRequestOperation request =
                AdminMaintenanceOperationFixture.submittedRequest(10L, 1L, NOW.minusHours(1));
        request.startCollection(NOW, NOW);
        request.changeProcessing(
                new MaintenanceProcessingUpdate(AdminMaintenanceProcessingStatus.DELAYED, "현장 확인", NOW.plusDays(3)),
                70L,
                NOW);
        return request;
    }
}

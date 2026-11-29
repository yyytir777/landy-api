package com.landy.admin.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.BeanUtils;
import org.springframework.test.util.ReflectionTestUtils;

import com.landy.admin.application.dto.AdminAlimtalkSummary;
import com.landy.admin.application.dto.AdminResolveAlimtalkCommand;
import com.landy.admin.domain.entity.AdminAlimtalk;
import com.landy.admin.domain.entity.AdminAlimtalkOutbox;
import com.landy.admin.domain.type.AdminAlimtalkRecipientType;
import com.landy.admin.domain.type.AdminAlimtalkStatus;
import com.landy.admin.domain.type.AdminAlimtalkTrigger;
import com.landy.admin.domain.type.AdminAlimtalkType;
import com.landy.admin.domain.type.AdminUsageFeature;
import com.landy.admin.global.exception.AdminErrorCode;
import com.landy.admin.global.exception.AdminException;
import com.landy.admin.implementation.AdminAlimtalkReader;
import com.landy.admin.implementation.AdminAlimtalkRemoteTemplateReader;
import com.landy.admin.implementation.AdminAlimtalkResolutionManager;
import com.landy.admin.implementation.AdminAlimtalkTemplateWriter;
import com.landy.admin.implementation.AdminAlimtalkTestSender;
import com.landy.admin.implementation.AdminUsageSettlement;
import com.landy.admin.infra.persistence.AdminAlimtalkOutboxRepository;
import com.landy.admin.infra.persistence.AdminAlimtalkQueryRepository;
import com.landy.admin.infra.persistence.AdminAlimtalkTemplateRepository;
import com.landy.admin.infra.solapi.AdminSolapiAlimtalkSender;
import com.landy.admin.infra.solapi.AdminSolapiTemplateClient;

@ExtendWith(MockitoExtension.class)
class AdminAlimtalkResolutionTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 9, 21, 10, 0);

    @Mock
    private AdminAlimtalkQueryRepository alimtalkQueryRepository;

    @Mock
    private AdminAlimtalkTemplateRepository adminAlimtalkTemplateRepository;

    @Mock
    private AdminAlimtalkOutboxRepository adminAlimtalkOutboxRepository;

    @Mock
    private AdminSolapiTemplateClient templateClient;

    @Mock
    private AdminSolapiAlimtalkSender sender;

    @Mock
    private AdminUsageSettlement usageSettlement;

    private AdminAlimtalkService service;

    @BeforeEach
    void wireBusinessSteps() {
        org.mockito.Mockito.lenient()
                .when(alimtalkQueryRepository.findById(1L))
                .thenAnswer(invocation -> Optional.of(alimtalk()));
        Clock clock = Clock.fixed(Instant.parse("2026-09-21T01:00:00Z"), ZoneId.of("Asia/Seoul"));
        AdminAlimtalkReader reader = new AdminAlimtalkReader(
                adminAlimtalkTemplateRepository, alimtalkQueryRepository, adminAlimtalkOutboxRepository);
        com.landy.admin.implementation.AdminAlimtalkSnapshotCodec codec =
                new com.landy.admin.implementation.AdminAlimtalkSnapshotCodec(
                        tools.jackson.databind.json.JsonMapper.builder().build());
        AdminAlimtalkTemplateWriter writer = new AdminAlimtalkTemplateWriter(reader, codec, clock);
        service = new AdminAlimtalkService(
                reader,
                new com.landy.admin.implementation.AdminAlimtalkTemplateManager(reader, templateClient, codec, writer),
                new AdminAlimtalkRemoteTemplateReader(reader, templateClient, codec),
                new AdminAlimtalkTestSender(reader, sender, codec),
                new AdminAlimtalkResolutionManager(reader, adminAlimtalkOutboxRepository, usageSettlement, clock));
    }

    @Test
    @DisplayName("READY 수동 종료 전에 발송이 선점되면 PENDING 종료로 우회하지 않는다")
    void refusesToReclassifyAnAttemptClaimedAfterTheReadyRead() {
        AdminAlimtalkOutbox outbox = attempt(AdminAlimtalkStatus.READY);
        given(adminAlimtalkOutboxRepository.findFirstByAlimtalkIdAndDeletedAtIsNullOrderByAlimtalkOutboxEventIdDesc(1L))
                .willReturn(Optional.of(outbox));
        // 조회 뒤 리스너가 선점해 PENDING이 됐으므로 READY 조건부 종료가 한 행도 바꾸지 못한다.
        given(adminAlimtalkOutboxRepository.discardReady(2L, "MANUAL", NOW)).willReturn(0);

        assertThatThrownBy(() -> service.resolveUnfinished(
                        1L, new AdminResolveAlimtalkCommand(AdminAlimtalkStatus.FAILED, null)))
                .isInstanceOfSatisfying(AdminException.class, exception -> {
                    assertThat(exception.getErrorCode()).isEqualTo(AdminErrorCode.ALIMTALK_NOT_PENDING);
                    assertThat(exception.getMessage())
                            .isEqualTo("제출 전 알림톡은 FAILED로, 대기 중이거나 사용량 예약이 남은 불명확 발송은 확인한 결과로 종결할 수 있습니다.");
                });

        verify(adminAlimtalkOutboxRepository, never()).finishPending(any(), any(), any(), any(), any());
        verifyNoInteractions(sender);
    }

    @Test
    @DisplayName("예약이 남은 UNKNOWN은 확인한 미발송 결과로 한 번 반환하고 재발송하지 않는다")
    void settlesUnknownUsageOnlyOnceAfterOperatorConfirmsFailure() {
        AdminAlimtalkOutbox unknown = attempt(AdminAlimtalkStatus.UNKNOWN);
        AdminAlimtalkOutbox failed = attempt(AdminAlimtalkStatus.FAILED);
        given(adminAlimtalkOutboxRepository.findFirstByAlimtalkIdAndDeletedAtIsNullOrderByAlimtalkOutboxEventIdDesc(1L))
                .willReturn(Optional.of(unknown), Optional.of(failed));
        given(usageSettlement.hasPending(10L, AdminUsageFeature.ALIMTALK, "1")).willReturn(true);
        given(adminAlimtalkOutboxRepository.finishUnknown(2L, AdminAlimtalkStatus.FAILED, null, "MANUAL", NOW))
                .willReturn(1);
        given(adminAlimtalkOutboxRepository.findById(2L)).willReturn(Optional.of(failed));

        AdminAlimtalkSummary summary =
                service.resolveUnfinished(1L, new AdminResolveAlimtalkCommand(AdminAlimtalkStatus.FAILED, null));
        assertThat(summary.status()).isEqualTo(AdminAlimtalkStatus.FAILED);
        assertThatThrownBy(() -> service.resolveUnfinished(
                        1L, new AdminResolveAlimtalkCommand(AdminAlimtalkStatus.FAILED, null)))
                .isInstanceOf(AdminException.class);
        verify(usageSettlement).settle(10L, AdminUsageFeature.ALIMTALK, "1", false);
        verifyNoInteractions(sender);
    }

    @Test
    @DisplayName("이미 정산됐거나 도입 전 UNKNOWN에는 무료 횟수를 새로 지급하지 않는다")
    void refusesUnknownWithoutOutstandingUsageReservation() {
        given(adminAlimtalkOutboxRepository.findFirstByAlimtalkIdAndDeletedAtIsNullOrderByAlimtalkOutboxEventIdDesc(1L))
                .willReturn(Optional.of(attempt(AdminAlimtalkStatus.UNKNOWN)));
        assertThatThrownBy(() -> service.resolveUnfinished(
                        1L, new AdminResolveAlimtalkCommand(AdminAlimtalkStatus.FAILED, null)))
                .isInstanceOf(AdminException.class);
        verify(adminAlimtalkOutboxRepository, never()).finishUnknown(any(), any(), any(), any(), any());
        verify(usageSettlement, never()).settle(any(), any(), any(), org.mockito.ArgumentMatchers.anyBoolean());
    }

    private AdminAlimtalkOutbox attempt(AdminAlimtalkStatus status) {
        AdminAlimtalkOutbox outbox = BeanUtils.instantiateClass(AdminAlimtalkOutbox.class);
        ReflectionTestUtils.setField(outbox, "alimtalkOutboxEventId", 2L);
        ReflectionTestUtils.setField(outbox, "alimtalkId", 1L);
        ReflectionTestUtils.setField(outbox, "status", status);
        return outbox;
    }

    private AdminAlimtalk alimtalk() {
        AdminAlimtalk alimtalk = BeanUtils.instantiateClass(AdminAlimtalk.class);
        ReflectionTestUtils.setField(alimtalk, "alimtalkId", 1L);
        ReflectionTestUtils.setField(alimtalk, "userId", 10L);
        ReflectionTestUtils.setField(alimtalk, "recipientType", AdminAlimtalkRecipientType.TENANT);
        ReflectionTestUtils.setField(alimtalk, "recipientId", 20L);
        ReflectionTestUtils.setField(alimtalk, "type", AdminAlimtalkType.DUE);
        ReflectionTestUtils.setField(alimtalk, "triggerSource", AdminAlimtalkTrigger.SCHEDULED);
        ReflectionTestUtils.setField(alimtalk, "billingMonth", LocalDate.of(2026, 9, 1));
        ReflectionTestUtils.setField(alimtalk, "targetDate", LocalDate.of(2026, 9, 20));
        ReflectionTestUtils.setField(alimtalk, "amount", 700_000L);
        return alimtalk;
    }
}

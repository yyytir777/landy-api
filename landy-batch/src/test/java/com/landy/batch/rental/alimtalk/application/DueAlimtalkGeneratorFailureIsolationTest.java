package com.landy.batch.rental.alimtalk.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.util.ReflectionTestUtils;

import com.landy.batch.rental.alimtalk.application.dto.DueAlimtalkCandidate;
import com.landy.batch.rental.alimtalk.application.dto.DueAlimtalkGenerationResult;
import com.landy.batch.rental.alimtalk.application.dto.PreparedDueAlimtalkUser;
import com.landy.batch.rental.alimtalk.implementation.DueAlimtalkAppender;
import com.landy.batch.rental.alimtalk.implementation.DueAlimtalkEligibility;
import com.landy.batch.rental.alimtalk.implementation.DueAlimtalkReader;
import com.landy.batch.rental.alimtalk.infra.batch.persistence.DueAlimtalkHistoryRepository;
import com.landy.batch.rental.room.implementation.ActiveRoomNameReader;
import com.landy.core.global.infra.persistence.ConstraintViolationClassifier;
import com.landy.core.rental.alimtalk.application.send.AlimtalkAccountGate;
import com.landy.core.rental.alimtalk.application.send.AlimtalkGateway;
import com.landy.core.rental.alimtalk.implementation.AlimtalkRecorder;
import com.landy.core.rental.alimtalk.implementation.message.AlimtalkMessageFactory;
import com.landy.core.rental.alimtalk.implementation.message.AlimtalkTemplateProvider;
import com.landy.core.rental.tenant.implementation.TenantBillingDataLoader;
import com.landy.core.rental.tenant.infra.persistence.TenantRepository;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;

@ExtendWith(MockitoExtension.class)
class DueAlimtalkGeneratorFailureIsolationTest {

    private static final LocalDate DATE = LocalDate.of(2026, 9, 5);

    @Mock
    private TenantRepository tenantRepository;

    @Mock
    private AlimtalkAccountGate accountGate;

    @Mock
    private DueAlimtalkHistoryRepository historyRepository;

    @Mock
    private TenantBillingDataLoader billingLoader;

    @Mock
    private ActiveRoomNameReader roomReader;

    @Mock
    private AlimtalkTemplateProvider templateProvider;

    @Mock
    private AlimtalkMessageFactory messageFactory;

    @Mock
    private AlimtalkGateway gateway;

    @Mock
    private AlimtalkRecorder recorder;

    private DueAlimtalkGenerator generator;

    @BeforeEach
    void setUp() {
        DueAlimtalkEligibility eligibility = new DueAlimtalkEligibility(
                accountGate, gateway, Clock.fixed(Instant.parse("2026-09-04T23:20:00Z"), ZoneId.of("Asia/Seoul")));
        ReflectionTestUtils.setField(eligibility, "deadline", LocalTime.of(8, 55));
        generator = new DueAlimtalkGenerator(
                new DueAlimtalkReader(
                        eligibility,
                        tenantRepository,
                        historyRepository,
                        billingLoader,
                        roomReader,
                        templateProvider,
                        messageFactory),
                new DueAlimtalkAppender(recorder, new ConstraintViolationClassifier(), eligibility));
        given(gateway.isConfigured()).willReturn(true);
        given(accountGate.isSendingAllowed(1L)).willReturn(true);
        // 저장 단계는 준비 결과를 그대로 쓰므로 임차인·템플릿·청구 조회를 하지 않는다.
    }

    @ParameterizedTest
    @CsvSource({"ux_alimtalks_send, 0, 1", "ck_alimtalk_outbox_status, 1, 0"})
    @DisplayName("발송 중복 제약만 정상 제외하고 다른 무결성 오류는 저장 실패로 보고한다")
    void onlyTreatsTheSendUniqueConstraintAsDuplicate(String constraint, long failures, long skipped) {
        given(recorder.recordRequest(any())).willThrow(new DataIntegrityViolationException(constraint));

        DueAlimtalkGenerationResult result = generator.createPrepared(new PreparedDueAlimtalkUser(
                1L, DATE, List.of(new DueAlimtalkCandidate(10L, YearMonth.from(DATE), 1_000_000L)), 0, 0));

        assertThat(result.recordFailures()).isEqualTo(failures);
        assertThat(result.skipped()).isEqualTo(skipped);
        assertThat(result.created()).isZero();
        verify(gateway, never()).submit(any(), any());
    }

    @ParameterizedTest
    @CsvSource({"USAGE_ALLOWANCE_EXHAUSTED,0,1", "SUBSCRIPTION_VERIFICATION_UNAVAILABLE,1,0"})
    @DisplayName("무료 횟수 소진은 정상 제외하고 기존 Pro 검증 장애는 관측 가능한 실패로 남긴다")
    void separatesExhaustedQuotaFromUnavailableSubscription(ErrorCode errorCode, long failures, long skipped) {
        given(recorder.recordRequest(any())).willThrow(BusinessException.of(errorCode));
        DueAlimtalkGenerationResult result = generator.createPrepared(new PreparedDueAlimtalkUser(
                1L, DATE, List.of(new DueAlimtalkCandidate(10L, YearMonth.from(DATE), 1_000_000L)), 0, 0));
        assertThat(result.recordFailures()).isEqualTo(failures);
        assertThat(result.skipped()).isEqualTo(skipped);
        assertThat(result.created()).isZero();
        verify(gateway, never()).submit(any(), any());
    }
}

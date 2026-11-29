package com.landy.core.rental.alimtalk.application.send;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.time.YearMonth;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.LoggerFactory;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

import com.landy.core.rental.alimtalk.application.message.AlimtalkMessage;
import com.landy.core.rental.alimtalk.domain.type.AlimtalkStatus;
import com.landy.core.rental.alimtalk.domain.type.AlimtalkType;
import com.landy.core.rental.alimtalk.implementation.AlimtalkRecorder;
import com.landy.core.rental.alimtalk.implementation.send.AlimtalkDispatcher;

@ExtendWith(MockitoExtension.class)
class AlimtalkDispatcherTest {

    private static final long OUTBOX_EVENT_ID = 77L;

    @Mock
    private AlimtalkGateway alimtalkGateway;

    @Mock
    private AlimtalkRecorder alimtalkRecorder;

    @Test
    @DisplayName("결과 기록이 실패해도 아는 값을 로그에 남기고 성공으로 접지 않는다")
    void leavesKnownResultInLogWhenRecordingFails() {
        AlimtalkMessage message = message();
        RuntimeException recordingFailure = new IllegalStateException("connection pool exhausted");
        given(alimtalkRecorder.markSubmitted(OUTBOX_EVENT_ID, message.billingMonth(), message.amount()))
                .willReturn(true);
        given(alimtalkGateway.submit(any(), anyString()))
                .willReturn(new AlimtalkSubmission(AlimtalkStatus.SENT, "M-abc123", "2000"));
        willThrow(recordingFailure).given(alimtalkRecorder).finish(anyLong(), any());

        List<ILoggingEvent> events = captureLogs(() -> {
            // 접수됐다고 돌려주면 호출자의 집계는 성공인데 DB는 PENDING이라 둘이 갈라진다.
            Throwable failure = catchThrowable(() -> dispatcher().dispatch(OUTBOX_EVENT_ID, message));
            assertThat(failure).isSameAs(recordingFailure);
        });

        assertThat(events).singleElement().satisfies(event -> {
            assertThat(event.getLevel()).isEqualTo(Level.ERROR);
            assertThat(event.getFormattedMessage())
                    .contains("수동 종결 필요")
                    .contains(String.valueOf(OUTBOX_EVENT_ID))
                    // 공급자 콘솔을 뒤지지 않고 이 로그만으로 닫을 수 있어야 한다.
                    .contains("SENT")
                    .contains("M-abc123");
            assertThat(event.getThrowableProxy().getMessage()).isEqualTo("connection pool exhausted");
        });
    }

    @Test
    @DisplayName("공급자 호출 실패는 접수 여부 불명이라 UNKNOWN으로 기록까지 마친다")
    void recordsUnknownWhenProviderCallFails() {
        AlimtalkMessage message = message();
        given(alimtalkRecorder.markSubmitted(OUTBOX_EVENT_ID, message.billingMonth(), message.amount()))
                .willReturn(true);
        given(alimtalkGateway.submit(any(), anyString())).willThrow(new IllegalStateException("timeout"));

        AlimtalkSubmission submission = dispatcher().dispatch(OUTBOX_EVENT_ID, message);

        assertThat(submission.status()).isEqualTo(AlimtalkStatus.UNKNOWN);
        verify(alimtalkRecorder).finish(OUTBOX_EVENT_ID, submission);
    }

    @Test
    @DisplayName("READY를 얻지 못하면 공급자를 아예 부르지 않는다")
    void refusesToSubmitWhenAttemptIsNotReady() {
        AlimtalkMessage message = message();
        given(alimtalkRecorder.markSubmitted(OUTBOX_EVENT_ID, message.billingMonth(), message.amount()))
                .willReturn(false);

        assertThat(catchThrowable(() -> dispatcher().dispatch(OUTBOX_EVENT_ID, message)))
                .isInstanceOf(IllegalStateException.class);
        verify(alimtalkGateway, never()).submit(any(), anyString());
    }

    private AlimtalkDispatcher dispatcher() {
        return new AlimtalkDispatcher(alimtalkGateway, alimtalkRecorder);
    }

    private AlimtalkMessage message() {
        return new AlimtalkMessage(
                AlimtalkType.OVERDUE,
                42L,
                YearMonth.of(2026, 9),
                1_000_000L,
                3,
                "01012345678",
                "pf-1",
                "tpl-1",
                Map.of(),
                "본문");
    }

    private List<ILoggingEvent> captureLogs(Runnable action) {
        Logger logger = (Logger) LoggerFactory.getLogger(AlimtalkDispatcher.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            action.run();
        } finally {
            logger.detachAppender(appender);
            appender.stop();
        }
        return appender.list;
    }
}

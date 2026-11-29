package com.landy.admin.global.exception;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

import com.landy.contractocr.global.exception.ContractOcrErrorCode;
import com.landy.contractocr.global.exception.ContractOcrException;
import com.landy.contractocr.global.exception.ContractOcrRetryableException;
import com.landy.contractocr.global.exception.ContractStorageUnavailableException;

/** 공용 처리기와 같은 로그 정책을 고정한다. 클라이언트 잘못(4xx)은 info, 서버·외부 연동 실패(5xx)만 원인과 함께 error다. */
class AdminExceptionHandlerLoggingTest {

    private final AdminExceptionHandler handler = new AdminExceptionHandler(false);
    private final ListAppender<ILoggingEvent> appender = new ListAppender<>();
    private Logger logger;

    @BeforeEach
    void attachAppender() {
        logger = (Logger) LoggerFactory.getLogger(AdminExceptionHandler.class);
        logger.setLevel(Level.DEBUG);
        appender.start();
        logger.addAppender(appender);
    }

    @AfterEach
    void detachAppender() {
        logger.detachAppender(appender);
        appender.stop();
    }

    @Test
    void clientErrorsAreLoggedAtInfoWithoutStackTrace() {
        handler.handleAdminException(AdminException.of(AdminErrorCode.ADMIN_FORBIDDEN));
        handler.handleContractOcrException(
                ContractOcrException.of(ContractOcrErrorCode.CONTRACT_OCR_ANALYSIS_NOT_ALLOWED));

        assertThat(levels()).containsExactly(Level.INFO, Level.INFO);
        assertThat(appender.list)
                .allSatisfy(event -> assertThat(event.getThrowableProxy()).isNull());
        assertThat(appender.list.getFirst().getFormattedMessage())
                .isEqualTo("[BusinessException] : code=ADMIN_FORBIDDEN, message=관리자 권한이 필요합니다.");
    }

    @Test
    void serverAndProviderFailuresAreLoggedAtErrorWithTheException() {
        handler.handleAdminException(AdminException.of(AdminErrorCode.FCM_TOPIC_SUBSCRIPTION_FAILED));
        handler.handleContractOcrException(
                ContractOcrException.of(ContractOcrErrorCode.CONTRACT_OCR_ANALYSIS_DISABLED));

        assertThat(levels()).containsExactly(Level.ERROR, Level.ERROR);
        assertThat(appender.list)
                .allSatisfy(event -> assertThat(event.getThrowableProxy()).isNotNull());
    }

    @Test
    void admissionSaturationIsNotLoggedAgainBecauseTheAdmissionCheckAlreadyRecordedIt() {
        handler.handleContractOcrRetryableException(new ContractOcrRetryableException(
                ContractOcrErrorCode.CONTRACT_OCR_GLOBAL_CONTRACT_CAPACITY_EXCEEDED, Duration.ofSeconds(30)));
        handler.handleContractOcrRetryableException(new ContractOcrRetryableException(
                ContractOcrErrorCode.CONTRACT_OCR_ADMISSION_CLOSED, Duration.ofSeconds(30)));

        assertThat(appender.list).isEmpty();
    }

    @Test
    void storageOutageLogsOnlyTheCauseTypeAtErrorWithoutStackTrace() {
        handler.handleContractOcrRetryableException(
                new ContractStorageUnavailableException(Duration.ofSeconds(5), new IllegalStateException("s3 secret")));
        handler.handleContractOcrRetryableException(
                new ContractStorageUnavailableException(Duration.ofSeconds(5), null));

        assertThat(levels()).containsExactly(Level.ERROR, Level.ERROR);
        assertThat(appender.list)
                .allSatisfy(event -> assertThat(event.getThrowableProxy()).isNull());
        assertThat(appender.list.stream().map(ILoggingEvent::getFormattedMessage))
                .containsExactly(
                        "[ContractOcrStorageUnavailable] S3 request failed: causeType=IllegalStateException",
                        "[ContractOcrStorageUnavailable] S3 request failed: causeType=unknown");
    }

    private List<Level> levels() {
        return appender.list.stream().map(ILoggingEvent::getLevel).toList();
    }
}

package com.landy.admin.implementation;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.LongSupplier;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import com.landy.admin.application.dto.AdminPropertyGeocodingResponse;
import com.landy.admin.application.dto.AdminPropertyGeocodingResponse.Failure;
import com.landy.admin.application.dto.AdminPropertyGeocodingResponse.StopReason;
import com.landy.admin.application.readmodel.AdminPropertyGeocodingCandidate;
import com.landy.admin.domain.vo.AdminGeocodingResult;
import com.landy.admin.global.exception.AdminErrorCode;
import com.landy.admin.global.exception.AdminException;
import com.landy.admin.infra.geocoding.AdminGeocodingProperties;
import com.landy.admin.infra.geocoding.AdminNaverGeocodingClient;
import com.landy.admin.infra.persistence.AdminPropertyRepository;

/** 한 번 읽은 전체 후보를 동기 처리한다. 외부 조회와 대기는 트랜잭션 밖에서 하고 각 좌표만 별도 writer로 커밋한다. */
@Component
public class AdminPropertyGeocodingManager {

    private static final Set<String> ADDRESS_FAILURES =
            Set.of("EMPTY_RESULT", "AMBIGUOUS_ADDRESS", "INVALID_COORDINATES");

    private final AdminPropertyRepository adminPropertyRepository;
    private final AdminNaverGeocodingClient adminNaverGeocodingClient;
    private final AdminPropertyCoordinateWriter adminPropertyCoordinateWriter;
    private final long intervalNanos;
    private final LongSupplier nanoTime;
    private final InterruptibleSleeper sleeper;

    @Autowired
    public AdminPropertyGeocodingManager(
            AdminPropertyRepository adminPropertyRepository,
            AdminNaverGeocodingClient adminNaverGeocodingClient,
            AdminPropertyCoordinateWriter adminPropertyCoordinateWriter,
            AdminGeocodingProperties adminGeocodingProperties) {
        this(
                adminPropertyRepository,
                adminNaverGeocodingClient,
                adminPropertyCoordinateWriter,
                adminGeocodingProperties,
                System::nanoTime,
                Thread::sleep);
    }

    AdminPropertyGeocodingManager(
            AdminPropertyRepository adminPropertyRepository,
            AdminNaverGeocodingClient adminNaverGeocodingClient,
            AdminPropertyCoordinateWriter adminPropertyCoordinateWriter,
            AdminGeocodingProperties adminGeocodingProperties,
            LongSupplier nanoTime,
            InterruptibleSleeper sleeper) {
        this.adminPropertyRepository = adminPropertyRepository;
        this.adminNaverGeocodingClient = adminNaverGeocodingClient;
        this.adminPropertyCoordinateWriter = adminPropertyCoordinateWriter;
        this.intervalNanos =
                adminGeocodingProperties.getMinimumRequestInterval().toNanos();
        this.nanoTime = nanoTime;
        this.sleeper = sleeper;
    }

    /** 조회 시점의 모든 후보를 한 번씩 시도하고 건별 저장 결과와 안전한 실패 사유를 집계한다. */
    public AdminPropertyGeocodingResponse geocode() {
        List<AdminPropertyGeocodingCandidate> candidates = adminPropertyRepository.findGeocodingCandidates();
        if (candidates.isEmpty()) {
            return new AdminPropertyGeocodingResponse(0, 0, 0, 0, 0, StopReason.EXHAUSTED, List.of());
        }
        if (!adminNaverGeocodingClient.hasCredentials()) {
            throw AdminException.of(AdminErrorCode.GEOCODING_UNAVAILABLE);
        }

        long lastCallStartedAt = 0;
        int attempted = 0;
        int updated = 0;
        int skipped = 0;
        List<Failure> failures = new ArrayList<>();
        StopReason stopReason = StopReason.EXHAUSTED;
        for (AdminPropertyGeocodingCandidate candidate : candidates) {
            if (Thread.currentThread().isInterrupted()) {
                throw AdminException.of(AdminErrorCode.INTERNAL_ERROR);
            }
            if (attempted > 0) {
                waitForRequestInterval(lastCallStartedAt);
            }
            lastCallStartedAt = nanoTime.getAsLong();
            AdminGeocodingResult result = adminNaverGeocodingClient.locate(candidate.address());
            attempted++;
            if (result.failure() != null) {
                failures.add(new Failure(candidate.propertyId(), result.failure()));
                if (!ADDRESS_FAILURES.contains(result.failure())) {
                    stopReason = StopReason.EXTERNAL_ERROR;
                    break;
                }
            } else {
                int affectedRows = adminPropertyCoordinateWriter.record(
                        candidate.propertyId(), candidate.address(), result.latitude(), result.longitude());
                if (affectedRows == 1) {
                    updated++;
                } else {
                    skipped++;
                }
            }
        }
        return new AdminPropertyGeocodingResponse(
                candidates.size(), attempted, updated, skipped, failures.size(), stopReason, List.copyOf(failures));
    }

    /** 공급자 요청 시작 사이의 최소 간격만 대기하며 중단 신호는 호출자에게 전파한다. */
    private void waitForRequestInterval(long lastCallStartedAt) {
        long elapsed = nanoTime.getAsLong() - lastCallStartedAt;
        long waitNanos = Math.max(0, intervalNanos - elapsed);
        if (waitNanos > 0) {
            try {
                sleeper.sleep(Duration.ofNanos(waitNanos));
            } catch (InterruptedException error) {
                Thread.currentThread().interrupt();
                throw AdminException.of(AdminErrorCode.INTERNAL_ERROR, error);
            }
        }
    }

    @FunctionalInterface
    interface InterruptibleSleeper {

        /** 최소 호출 간격을 채우기 위해 대기한다. */
        void sleep(Duration duration) throws InterruptedException;
    }
}

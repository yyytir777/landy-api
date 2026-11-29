package com.landy.core.maintenance.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import com.landy.core.fixture.MaintenanceCommandFixtures;
import com.landy.core.fixture.MaintenanceEntityFixtures;
import com.landy.core.maintenance.domain.entity.MaintenanceQuote;
import com.landy.core.maintenance.domain.entity.MaintenanceRequest;
import com.landy.core.maintenance.domain.entity.MaintenanceVendor;
import com.landy.core.maintenance.domain.type.MaintenanceCategory;
import com.landy.core.maintenance.domain.type.MaintenanceCloseReason;
import com.landy.core.maintenance.domain.type.MaintenanceQuoteStatus;
import com.landy.core.maintenance.domain.type.MaintenanceQuoteType;
import com.landy.core.maintenance.domain.type.MaintenanceRequestStatus;
import com.landy.core.maintenance.domain.type.MaintenanceTiming;
import com.landy.core.maintenance.domain.type.MaintenanceVendorStatus;
import com.landy.core.maintenance.domain.vo.MaintenanceDraftData;
import com.landy.core.maintenance.implementation.MaintenancePhotoManager;
import com.landy.core.maintenance.implementation.MaintenanceRequestManager;
import com.landy.core.maintenance.implementation.assembler.MaintenanceResponseAssembler;
import com.landy.core.maintenance.infra.persistence.MaintenanceQuoteRepository;
import com.landy.core.maintenance.infra.persistence.MaintenanceRequestRepository;
import com.landy.core.maintenance.infra.persistence.MaintenanceVendorRepository;
import com.landy.core.rental.property.infra.persistence.PropertyRepository;
import com.landy.core.user.infra.persistence.UserRepository;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;
import com.landy.usecases.maintenance.application.type.ExternalMaintenanceCloseReason;
import com.landy.usecases.maintenance.application.type.ExternalMaintenanceQuoteStatus;

class MaintenanceWorkflowTest {

    final LocalDateTime now = LocalDateTime.of(2026, 9, 17, 14, 0);
    final Clock clock = Clock.fixed(now.atZone(ZoneId.of("Asia/Seoul")).toInstant(), ZoneId.of("Asia/Seoul"));
    final MaintenanceRequestRepository requests = mock(MaintenanceRequestRepository.class);
    final MaintenanceQuoteRepository quotes = mock(MaintenanceQuoteRepository.class);
    final MaintenanceVendorRepository vendors = mock(MaintenanceVendorRepository.class);
    final PropertyRepository properties = mock(PropertyRepository.class);
    final UserRepository users = mock(UserRepository.class);
    final MaintenancePhotoManager photos = mock(MaintenancePhotoManager.class);
    MaintenanceRequest request;

    @BeforeEach
    void setup() {
        request = MaintenanceRequest.createDraft(1L, draft());
        ReflectionTestUtils.setField(request, "requestId", 10L);
        when(requests.findActiveByRequestIdForUpdate(10L)).thenReturn(Optional.of(request));
    }

    MaintenanceDraftData draft() {
        return new MaintenanceDraftData(
                null,
                "서울",
                null,
                null,
                null,
                MaintenanceCategory.CLEANING,
                "집 전체의 청소가 필요합니다",
                MaintenanceTiming.ASAP,
                List.of(20L));
    }

    @Test
    void submitCreatesExactlyOneTargetAndRetryPreservesIds() {
        var vendor = MaintenanceEntityFixtures.activeVendor("업체", List.of(MaintenanceCategory.CLEANING));
        ReflectionTestUtils.setField(vendor, "vendorId", 20L);
        when(vendors.findByVendorIdInAndStatusAndDeletedAtIsNull(List.of(20L), MaintenanceVendorStatus.ACTIVE))
                .thenReturn(List.of(vendor));
        var command = new MaintenanceRequestManager(requests, quotes, vendors, properties, photos, clock, users);
        command.submit(1L, 10L);
        command.submit(1L, 10L);
        assertThat(request.getStatus()).isEqualTo(MaintenanceRequestStatus.SUBMITTED);
        assertThat(request.getDraftVendorIds()).isEmpty();
        verify(quotes, times(1)).saveAll(argThat(rows -> ((List<?>) rows).size() == 1));
    }

    @Test
    void incompleteDraftAndForeignOwnerCannotSubmit() {
        request.replaceDraft(new MaintenanceDraftData(null, null, null, null, null, null, null, null, null));
        var command = new MaintenanceRequestManager(requests, quotes, vendors, properties, photos, clock, users);
        assertThatThrownBy(() -> command.submit(1L, 10L)).hasMessageContaining("유지보수");
        assertThatThrownBy(() -> command.submit(2L, 10L)).isInstanceOf(RuntimeException.class);
        assertThat(request.getStatus()).isEqualTo(MaintenanceRequestStatus.DRAFT);
    }

    @Test
    void missingCategoryWithValidVendorReturnsValidationErrorWithoutSavingQuote() {
        MaintenanceDraftData data = draft();
        request.replaceDraft(new MaintenanceDraftData(
                data.propertyId(),
                data.addressSnapshot(),
                data.latitude(),
                data.longitude(),
                data.locationDetail(),
                null,
                data.description(),
                data.preferredTiming(),
                data.draftVendorIds()));
        MaintenanceVendor vendor = MaintenanceEntityFixtures.activeVendor("업체", List.of(MaintenanceCategory.CLEANING));
        ReflectionTestUtils.setField(vendor, "vendorId", 20L);
        when(vendors.findByVendorIdInAndStatusAndDeletedAtIsNull(List.of(20L), MaintenanceVendorStatus.ACTIVE))
                .thenReturn(List.of(vendor));
        MaintenanceRequestManager command =
                new MaintenanceRequestManager(requests, quotes, vendors, properties, photos, clock, users);

        assertThatThrownBy(() -> command.submit(1L, 10L))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        exception -> assertThat(exception.getErrorCode())
                                .isEqualTo(ErrorCode.MAINTENANCE_VALIDATION_FAILED));
        assertThat(request.getStatus()).isEqualTo(MaintenanceRequestStatus.DRAFT);
        verifyNoInteractions(quotes);
    }

    @Test
    void submitRetryAfterDeadlineClosesRequestAndOnlyUnansweredQuotesAtPlannedTime() {
        request.submit(now.minusHours(50));
        MaintenanceEntityFixtures.collecting(request, now.minusHours(49));
        var unanswered = MaintenanceEntityFixtures.delivered(
                MaintenanceQuote.createPending(10L, 20L, "대기 업체"), now.minusHours(49));
        var answered = replied(21L, response(MaintenanceQuoteType.RANGE, 100L, 200L, now.minusHours(2)));
        when(quotes.findByRequestIdAndDeletedAtIsNullOrderByQuoteIdAsc(10L)).thenReturn(List.of(unanswered, answered));
        var command = new MaintenanceRequestManager(requests, quotes, vendors, properties, photos, clock, users);

        command.submit(1L, 10L);

        assertThat(request.getStatus()).isEqualTo(MaintenanceRequestStatus.CLOSED);
        assertThat(request.getCloseReason()).isEqualTo(MaintenanceCloseReason.DEADLINE);
        assertThat(request.getClosedAt()).isEqualTo(now.minusHours(1));
        assertThat(request.getProcessingStatus()).isNull();
        assertThat(unanswered.getStatus()).isEqualTo(MaintenanceQuoteStatus.EXPIRED);
        assertThat(unanswered.getProcessingStatus()).isNull();
        assertThat(answered.getStatus()).isEqualTo(MaintenanceQuoteStatus.RECEIVED);
        verify(quotes, times(0)).saveAll(argThat(rows -> true));
    }

    @Test
    void comparisonCountsAndTotalsNeverTreatUnknownCostsAsZero() {
        request.submit(now);
        MaintenanceEntityFixtures.collecting(request, now);
        var pending = MaintenanceQuote.createPending(10L, 20L, "대기");
        var range = replied(21L, response(MaintenanceQuoteType.RANGE, 100L, 200L, now));
        var site = replied(22L, response(MaintenanceQuoteType.SITE_VISIT_REQUIRED, null, null, now));
        var declined = MaintenanceQuote.createPending(10L, 23L, "업체");
        ReflectionTestUtils.setField(declined, "quoteId", 23L);
        MaintenanceEntityFixtures.declined(MaintenanceEntityFixtures.delivered(declined, now), now, "불가");
        var list = MaintenanceResponseAssembler.quotes(request, List.of(pending, range, site, declined), now);
        var counts = MaintenanceResponseAssembler.counts(list);
        assertThat(counts.targetCount()).isEqualTo(4);
        assertThat(counts.receivedCount()).isEqualTo(2);
        assertThat(counts.pricedQuoteCount()).isEqualTo(1);
        assertThat(counts.declinedCount()).isEqualTo(1);
        assertThat(counts.pendingCount()).isEqualTo(1);
        assertThat(list.stream()
                        .filter(q -> q.vendorId() == 21L)
                        .findFirst()
                        .orElseThrow()
                        .totalMinAmount())
                .isEqualTo(110L);
        assertThat(list.stream()
                        .filter(q -> q.vendorId() == 22L)
                        .findFirst()
                        .orElseThrow()
                        .totalMinAmount())
                .isNull();
        assertThat(MaintenanceResponseAssembler.quotes(request, List.of(pending), now.plusHours(48))
                        .getFirst()
                        .status())
                .isEqualTo(ExternalMaintenanceQuoteStatus.EXPIRED);
        assertThat(request.getStatus()).isEqualTo(MaintenanceRequestStatus.COLLECTING);
    }

    @Test
    void submittedDraftIsFrozenAndDuplicateTargetsAreRejected() {
        request.submit(now);
        var command = new MaintenanceRequestManager(requests, quotes, vendors, properties, photos, clock, users);
        assertThatThrownBy(() -> command.replace(1L, 10L, MaintenanceCommandFixtures.draft(draft())))
                .isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> command.delete(1L, 10L)).isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() ->
                        new MaintenanceDraftData(null, null, null, null, null, null, null, null, List.of(20L, 20L)))
                .isInstanceOf(RuntimeException.class);
    }

    @Test
    void activePropertyMustBelongToOwnerAndPendingPhotosPreventSubmit() {
        var property = com.landy.core.rental.property.domain.entity.Property.builder()
                .userId(2L)
                .name("건물")
                .build();
        when(properties.findByPropertyIdAndDeletedAtIsNull(99L)).thenReturn(Optional.of(property));
        var command = new MaintenanceRequestManager(requests, quotes, vendors, properties, photos, clock, users);
        var data = draft();
        var foreign = new MaintenanceDraftData(
                99L,
                data.addressSnapshot(),
                null,
                null,
                null,
                data.category(),
                data.description(),
                data.preferredTiming(),
                data.draftVendorIds());
        assertThatThrownBy(() -> command.replace(1L, 10L, MaintenanceCommandFixtures.draft(foreign)))
                .isInstanceOf(com.landy.usecases.global.exception.BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(com.landy.usecases.global.exception.ErrorCode.MAINTENANCE_FORBIDDEN);
        doThrow(com.landy.usecases.global.exception.BusinessException.of(
                        com.landy.usecases.global.exception.ErrorCode.MAINTENANCE_PHOTO_UPLOAD_PENDING))
                .when(photos)
                .assertReadyForSubmission(10L);
        assertThatThrownBy(() -> command.submit(1L, 10L)).isInstanceOf(RuntimeException.class);
        assertThat(request.getStatus()).isEqualTo(MaintenanceRequestStatus.DRAFT);
    }

    @Test
    void vendorsAreRevalidatedAtSubmission() {
        var vendor = MaintenanceEntityFixtures.activeVendor("배관업체", List.of(MaintenanceCategory.PLUMBING));
        when(vendors.findByVendorIdInAndStatusAndDeletedAtIsNull(List.of(20L), MaintenanceVendorStatus.ACTIVE))
                .thenReturn(List.of(vendor));
        var command = new MaintenanceRequestManager(requests, quotes, vendors, properties, photos, clock, users);
        assertThatThrownBy(() -> command.submit(1L, 10L)).isInstanceOf(RuntimeException.class);
        assertThat(request.getStatus()).isEqualTo(MaintenanceRequestStatus.DRAFT);
    }

    @Test
    void unknownExtraCostMakesTotalNullAndManualCutoffWinsOverLaterScheduledDeadline() {
        request.submit(now);
        MaintenanceEntityFixtures.collecting(request, now);
        request.close(MaintenanceCloseReason.MANUAL, now.plusHours(1));
        var quote = MaintenanceEntityFixtures.received(
                MaintenanceEntityFixtures.delivered(MaintenanceQuote.createPending(10L, 20L, "업체"), now),
                MaintenanceQuoteType.RANGE,
                now,
                100L,
                200L,
                null,
                null,
                null,
                true,
                null,
                null,
                List.of());
        assertThat(MaintenanceResponseAssembler.quote(request, quote, now.plusDays(3))
                        .totalMinAmount())
                .isNull();
        assertThat(MaintenanceResponseAssembler.request(request, now.plusDays(3))
                        .closeReason())
                .isEqualTo(ExternalMaintenanceCloseReason.MANUAL);
        assertThat(request.getClosedAt()).isEqualTo(now.plusHours(1));
    }

    MaintenanceQuote replied(long vendor, Reply reply) {
        var quote = MaintenanceQuote.createPending(10L, vendor, "업체");
        ReflectionTestUtils.setField(quote, "quoteId", vendor);
        MaintenanceEntityFixtures.delivered(quote, now);
        return MaintenanceEntityFixtures.received(
                quote,
                reply.type(),
                reply.responded(),
                reply.min(),
                reply.max(),
                true,
                null,
                null,
                false,
                10L,
                20L,
                List.of());
    }

    Reply response(MaintenanceQuoteType type, Long min, Long max, LocalDateTime responded) {
        return new Reply(type, min, max, responded);
    }

    /** 이동비 포함·재료비 별도(10~20) 회신의 가변 값이다. */
    record Reply(MaintenanceQuoteType type, Long min, Long max, LocalDateTime responded) {}
}

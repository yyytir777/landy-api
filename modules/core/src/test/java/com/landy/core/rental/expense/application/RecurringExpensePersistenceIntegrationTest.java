package com.landy.core.rental.expense.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.willReturn;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.UUID;

import jakarta.persistence.EntityManager;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Transactional;

import com.landy.core.fixture.CoreIntegrationTestApplication;
import com.landy.core.rental.expense.domain.entity.ExpenseException;
import com.landy.core.rental.expense.infra.persistence.ExpenseExceptionRepository;
import com.landy.core.rental.expense.infra.persistence.ExpenseRepository;
import com.landy.core.rental.implementation.RentalUserDataLifecycle;
import com.landy.core.rental.property.domain.entity.Property;
import com.landy.core.rental.property.implementation.PropertyRemover;
import com.landy.core.rental.property.infra.persistence.PropertyRepository;
import com.landy.core.rental.room.domain.entity.Room;
import com.landy.core.rental.room.implementation.RoomManager;
import com.landy.core.rental.room.infra.persistence.RoomRepository;
import com.landy.core.rental.tenant.domain.entity.Tenant;
import com.landy.core.rental.tenant.domain.type.ContractType;
import com.landy.core.rental.tenant.implementation.TenantRemover;
import com.landy.core.rental.tenant.infra.persistence.TenantRepository;
import com.landy.core.user.domain.entity.User;
import com.landy.core.user.domain.type.OAuthProvider;
import com.landy.core.user.domain.type.UserStatus;
import com.landy.core.user.infra.persistence.UserRepository;
import com.landy.usecases.global.application.query.PageQuery;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;
import com.landy.usecases.rental.application.RentalQueryUseCase;
import com.landy.usecases.rental.application.dto.RentalSummaryResponse;
import com.landy.usecases.rental.expense.application.ExpenseUseCase;
import com.landy.usecases.rental.expense.application.dto.CreateExpenseCommand;
import com.landy.usecases.rental.expense.application.dto.ExpenseListResponse;
import com.landy.usecases.rental.expense.application.dto.ExpenseResponse;
import com.landy.usecases.rental.expense.application.dto.RecurrenceCommand;
import com.landy.usecases.rental.expense.application.dto.SaveExpenseCommand;
import com.landy.usecases.rental.expense.application.type.ExternalExpenseCategory;
import com.landy.usecases.rental.expense.application.type.ExternalExpenseScope;
import com.landy.usecases.rental.expense.application.type.ExternalExpenseType;
import com.landy.usecases.rental.expense.application.type.ExternalRecurrenceFrequency;

/** 실제 공개 작업과 저장소로 정기 규칙 분할·예외 보존·종료·집계·탈퇴를 검증한다. */
@ActiveProfiles({"test", "core-integration-test"})
@SpringBootTest(
        classes = CoreIntegrationTestApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = "spring.config.import=classpath:landy-runtime.yml,classpath:landy-test.yml")
@Transactional
class RecurringExpensePersistenceIntegrationTest {

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private PropertyRepository propertyRepository;

    @Autowired
    private RoomRepository roomRepository;

    @Autowired
    private ExpenseRepository expenseRepository;

    @Autowired
    private TenantRepository tenantRepository;

    @Autowired
    private TenantRemover tenantRemover;

    @Autowired
    private ExpenseExceptionRepository exceptionRepository;

    @Autowired
    private RentalUserDataLifecycle rentalLifecycle;

    @Autowired
    private PropertyRemover propertyRemover;

    @Autowired
    private RoomManager roomManager;

    @Autowired
    private EntityManager entityManager;

    @Autowired
    private ExpenseUseCase expenseUseCase;

    @Autowired
    private RentalQueryUseCase rentalQueryUseCase;

    @MockitoBean
    private Clock clock;

    private Long userId;
    private Long actorId;
    private Long propertyId;
    private Long roomId;

    @BeforeEach
    void setUp() {
        today("2026-09-12");
        userId = createUser().getUserId();
        actorId = userId;
        propertyId = propertyRepository
                .save(Property.builder().userId(userId).name("공덕빌라").build())
                .getPropertyId();
        roomId = roomRepository
                .save(Room.builder()
                        .userId(userId)
                        .propertyId(propertyId)
                        .name("302")
                        .build())
                .getRoomId();
    }

    @Test
    void showsTheWholeFutureMonthAndDeductsFromProfitOnlyWhenTheDateArrivesWithoutWritingOccurrences() {
        today("2026-08-15");
        long id = create("2026-08-15", "MONTHLY", 1, null, 100, null);
        today("2026-09-01");
        ExpenseListResponse future = monthly("2026-09");
        assertThat(future.to()).isEqualTo(LocalDate.of(2026, 9, 30));
        assertThat(future.calculatedDate()).isEqualTo(LocalDate.of(2026, 9, 1));
        assertThat(future.items()).singleElement().satisfies(item -> {
            assertThat(item.scheduledDate()).isEqualTo(LocalDate.of(2026, 9, 15));
            assertThat(item.expenseId()).isEqualTo(id);
            assertThat(item.type()).isEqualTo(ExternalExpenseType.RECURRING);
        });
        assertThat(future.summary().amount()).isZero();
        assertThat(future.scheduledSummary().amount()).isEqualTo(100);
        assertThat(detail(id, "2026-09-15").amount()).isEqualTo(100);
        RentalSummaryResponse beforeDue = rentalQueryUseCase.getSummary(actorId, YearMonth.of(2026, 9), null, 6);
        assertThat(beforeDue.current().expense().amount()).isZero();
        assertThat(beforeDue.current().netAmount()).isZero();

        today("2026-09-15");
        ExpenseListResponse arrived = monthly("2026-09");
        assertThat(arrived.summary().amount()).isEqualTo(100);
        assertThat(arrived.scheduledSummary().amount()).isZero();
        RentalSummaryResponse onDue = rentalQueryUseCase.getSummary(actorId, YearMonth.of(2026, 9), null, 6);
        assertThat(onDue.current().expense().amount()).isEqualTo(100);
        assertThat(onDue.current().netAmount()).isEqualTo(-100);
        monthly("2026-09");
        assertThat(expenseRepository.count()).isOne();
        assertThat(exceptionRepository.count()).isZero();
    }

    @Test
    void longTrendUsesTheSameRecurringOverridesSkipsAndMonthEndDates() {
        today("2024-10-31");
        long id = create("2024-10-31", "MONTHLY", 1, null, 100, null);
        replace(id, "2024-11-30", "THIS_OCCURRENCE", body("2024-11-30", 250, null, null));
        remove(id, "2024-12-31", "THIS_OCCURRENCE");
        today("2026-10-27");
        entityManager.flush();
        entityManager.clear();

        RentalSummaryResponse response = rentalQueryUseCase.getSummary(actorId, YearMonth.of(2026, 10), null, 24);

        assertThat(response.trend()).hasSize(24);
        assertThat(response.trend().getFirst())
                .isEqualTo(new RentalSummaryResponse.TrendPoint(YearMonth.of(2024, 11), 0L, 250L, -250L));
        assertThat(response.trend().get(1).expenseAmount()).isZero();
        assertThat(response.trend().get(3))
                .isEqualTo(new RentalSummaryResponse.TrendPoint(YearMonth.of(2025, 2), 0L, 100L, -100L));
        assertThat(response.trend().getLast().expenseAmount()).isZero();
        // 24개월 중 건너뛴 12월과 아직 도래하지 않은 마지막 10월을 빼고, 첫 회차만 250원이다.
        assertThat(response.trend().stream()
                        .mapToLong(RentalSummaryResponse.TrendPoint::expenseAmount)
                        .sum())
                .isEqualTo(2350L);
        assertThat(monthly("2024-11").summary().amount()).isEqualTo(250L);
        assertThat(monthly("2024-12").summary().amount()).isZero();
        assertThat(monthly("2025-02").summary().amount()).isEqualTo(100L);
        assertThat(expenseRepository.count()).isOne();
        assertThat(exceptionRepository.count()).isEqualTo(2L);
    }

    @Test
    void mergesTypesBeforePagingAndKeepsAllFilteredTotals() {
        create("2026-09-12", "DAILY", 3, "2026-09-18", 100, null);
        create("2026-09-12", "WEEKLY", 1, "2026-09-19", 200, roomId);
        long once = createOnce("2026-09-12", 50, null);
        assertThat(expenseUseCase.getExpense(actorId, once, null).type()).isEqualTo(ExternalExpenseType.ONCE);
        ExpenseListResponse first = list("2026-09", null, null, null, 0, 1);
        assertThat(first.items())
                .singleElement()
                .satisfies(item -> assertThat(item.spentAt()).isEqualTo(LocalDate.of(2026, 9, 19)));
        assertThat(first.summary().amount()).isEqualTo(350);
        assertThat(first.summary().count()).isEqualTo(3);
        assertThat(first.scheduledSummary().amount()).isEqualTo(400);
        assertThat(first.scheduledSummary().count()).isEqualTo(3);
        assertThat(first.hasNext()).isTrue();
        ExpenseListResponse last = list("2026-09", null, null, null, 5, 1);
        assertThat(last.items()).hasSize(1);
        assertThat(last.summary().amount()).isEqualTo(350);
        assertThat(last.hasNext()).isFalse();
        ExpenseListResponse onceOnly = list("2026-09", null, null, ExternalExpenseType.ONCE, 0, 20);
        assertThat(onceOnly.items()).singleElement().satisfies(item -> {
            assertThat(item.scheduledDate()).isNull();
            assertThat(item.recurrence()).isNull();
        });
        assertThat(onceOnly.summary().amount()).isEqualTo(50);
        ExpenseListResponse recurringOnly = list("2026-09", null, null, ExternalExpenseType.RECURRING, 0, 20);
        assertThat(recurringOnly.items()).hasSize(5);
        assertThat(recurringOnly.summary().amount()).isEqualTo(300);
    }

    @Test
    void overridesInPlaceBeforeCategoryFilteringAndSkipsOnlyTheSelectedOccurrence() {
        long id = create("2026-09-12", "MONTHLY", 1, null, 100, roomId);
        ExpenseResponse titled = replace(
                id,
                "2026-10-12",
                "THIS_OCCURRENCE",
                titled(body("2026-10-12", 500, roomId, null), ExternalExpenseCategory.UTILITIES, "대청소비"));
        assertThat(titled.title()).isEqualTo("대청소비");
        ExpenseResponse overridden = replace(
                id,
                "2026-10-12",
                "THIS_OCCURRENCE",
                titled(body("2026-10-12", 900, roomId, null), ExternalExpenseCategory.OTHER, null));
        assertThat(overridden.type()).isEqualTo(ExternalExpenseType.RECURRING);
        assertThat(overridden.amount()).isEqualTo(900);
        assertThat(overridden.title()).isNull();
        assertThat(list("2026-10", null, ExternalExpenseCategory.UTILITIES, null, 0, 20)
                        .items())
                .isEmpty();
        assertThat(list("2026-10", null, ExternalExpenseCategory.OTHER, null, 0, 20)
                        .scheduledSummary()
                        .amount())
                .isEqualTo(900);
        assertThat(detail(id, "2026-09-12").amount()).isEqualTo(100);
        remove(id, "2026-10-12", "THIS_OCCURRENCE");
        assertThat(monthly("2026-10").items()).isEmpty();
        failure(() -> detail(id, "2026-10-12"), ErrorCode.EXPENSE_NOT_FOUND);
        assertThat(detail(id, "2026-11-12").amount()).isEqualTo(100);
        assertThat(expenseRepository.count()).isOne();
        assertThat(exceptionRepository.count()).isOne();
    }

    @Test
    void earlierFutureEditPreservesLaterExceptionsAndClearsOnlyTheSelectedOverride() {
        today("2025-06-01");
        long id = create("2025-06-15", "MONTHLY", 1, null, 100, null);
        replace(id, "2025-12-15", "THIS_AND_FUTURE", body("2025-12-15", 200, null, recurrence("MONTHLY", 1, null)));
        replace(
                id,
                "2026-02-15",
                "THIS_OCCURRENCE",
                titled(body("2026-02-15", 999, null, null), ExternalExpenseCategory.OTHER, "대청소비"));
        Long exceptionId = exception(id, "2026-02-15").getExpenseExceptionId();
        replace(id, "2025-10-15", "THIS_OCCURRENCE", body("2025-10-15", 111, null, null));
        replace(id, "2025-11-15", "THIS_OCCURRENCE", body("2025-11-15", 555, null, null));
        Long selectedExceptionId = exception(id, "2025-11-15").getExpenseExceptionId();
        remove(id, "2026-01-15", "THIS_OCCURRENCE");
        ExpenseResponse replacement = replace(
                id, "2025-11-15", "THIS_AND_FUTURE", body("2025-11-15", 300, null, recurrence("MONTHLY", 1, null)));
        assertThat(replacement.expenseId()).isEqualTo(id);
        assertThat(replacement.amount()).isEqualTo(300);
        entityManager.flush();
        entityManager.clear();
        assertThat(detail(id, "2025-09-15").amount()).isEqualTo(100);
        assertThat(detail(id, "2025-09-15").recurrence().endDate()).isNull();
        assertThat(detail(id, "2025-10-15").amount()).isEqualTo(111);
        assertThat(detail(id, "2025-12-15").amount()).isEqualTo(300);
        assertThat(monthly("2026-01").items()).isEmpty();
        ExpenseResponse preserved = detail(id, "2026-02-15");
        assertThat(preserved.amount()).isEqualTo(999);
        assertThat(preserved.category()).isEqualTo(ExternalExpenseCategory.OTHER);
        assertThat(preserved.title()).isEqualTo("대청소비");
        assertThat(monthly("2026-02").scheduledSummary().amount()).isEqualTo(999);
        assertThat(exception(id, "2026-02-15").getExpenseExceptionId()).isEqualTo(exceptionId);
        assertThat(exception(id, "2026-02-15").isDeleted()).isFalse();
        assertThat(exception(id, "2026-01-15").isDeleted()).isFalse();
        assertThat(exception(id, "2025-11-15").isDeleted()).isTrue();
        assertThat(expenseRepository.findActiveSeries(id)).hasSize(2);
        assertThat(replace(id, "2025-11-15", "THIS_OCCURRENCE", body("2025-11-15", 400, null, null))
                        .amount())
                .isEqualTo(400);
        assertThat(exception(id, "2025-11-15").getExpenseExceptionId()).isEqualTo(selectedExceptionId);
        assertThat(exception(id, "2025-11-15").isDeleted()).isFalse();
        assertThat(exceptionRepository.count()).isEqualTo(4);
    }

    @Test
    void changingCadenceAndEndDateKeepsMatchingExceptionsAndDoesNotRestoreRemovedOnes() {
        long id = create("2026-09-12", "DAILY", 1, "2026-09-30", 100, null);
        for (int day : new int[] {12, 13, 15, 21}) {
            String date = "2026-09-" + day;
            replace(id, date, "THIS_OCCURRENCE", body(date, day * 10, null, null));
        }
        remove(id, "2026-09-14", "THIS_OCCURRENCE");
        remove(id, "2026-09-18", "THIS_OCCURRENCE");
        // 최초 행 갱신 후 12/15/18일만 남으며 15일 OVERRIDE와 18일 SKIP은 보존한다.
        ExpenseResponse edited = replace(
                id,
                "2026-09-12",
                "THIS_AND_FUTURE",
                body("2026-09-12", 200, null, recurrence("DAILY", 3, "2026-09-18")));
        assertThat(edited.expenseId()).isEqualTo(id);
        assertThat(edited.amount()).isEqualTo(200);
        entityManager.flush();
        entityManager.clear();
        ExpenseListResponse month = monthly("2026-09");
        assertThat(month.items()).hasSize(2);
        assertThat(month.summary().amount()).isEqualTo(200);
        assertThat(month.scheduledSummary().amount()).isEqualTo(150);
        for (String date : new String[] {"2026-09-12", "2026-09-13", "2026-09-14", "2026-09-21"}) {
            assertThat(exception(id, date).isDeleted()).as(date).isTrue();
        }
        assertThat(exception(id, "2026-09-15").isDeleted()).isFalse();
        assertThat(exception(id, "2026-09-18").isDeleted()).isFalse();
        replace(
                id,
                "2026-09-12",
                "THIS_AND_FUTURE",
                body("2026-09-12", 300, null, recurrence("DAILY", 1, "2026-09-24")));
        for (String date : new String[] {"2026-09-13", "2026-09-14", "2026-09-21"}) {
            assertThat(detail(id, date).amount()).isEqualTo(300);
            assertThat(exception(id, date).isDeleted()).as(date).isTrue();
        }
        assertThat(detail(id, "2026-09-15").amount()).isEqualTo(150);
        failure(() -> detail(id, "2026-09-18"), ErrorCode.EXPENSE_NOT_FOUND);
    }

    @Test
    void keepsTheOriginalMonthEndAnchorOnAmountEditsAndReportsTheFinalSeriesEnd() {
        today("2026-01-01");
        long id = create("2026-01-31", "MONTHLY", 1, "2026-12-31", 100, null);
        replace(id, "2026-03-31", "THIS_OCCURRENCE", body("2026-03-31", 900, null, null));
        remove(id, "2026-04-30", "THIS_OCCURRENCE");
        replace(id, "2026-07-31", "THIS_OCCURRENCE", body("2026-07-31", 700, null, null));
        remove(id, "2026-08-31", "THIS_OCCURRENCE");
        ExpenseResponse edited = replace(
                id,
                "2026-02-28",
                "THIS_AND_FUTURE",
                body("2026-02-28", 200, null, recurrence("MONTHLY", 1, "2026-06-30")));
        assertThat(edited.recurrence().anchorDate()).isEqualTo(LocalDate.of(2026, 1, 31));
        assertThat(detail(id, "2026-01-31").amount()).isEqualTo(100);
        assertThat(detail(id, "2026-01-31").recurrence().endDate()).isEqualTo(LocalDate.of(2026, 6, 30));
        assertThat(detail(id, "2026-03-31").amount()).isEqualTo(900);
        failure(() -> detail(id, "2026-03-28"), ErrorCode.EXPENSE_NOT_FOUND);
        assertThat(monthly("2026-04").items()).isEmpty();
        assertThat(monthly("2026-07").items()).isEmpty();
        assertThat(exception(id, "2026-03-31").isDeleted()).isFalse();
        assertThat(exception(id, "2026-04-30").isDeleted()).isFalse();
        assertThat(exception(id, "2026-07-31").isDeleted()).isTrue();
        assertThat(exception(id, "2026-08-31").isDeleted()).isTrue();
    }

    @Test
    void cadenceChangesStartAtTheSelectedDateAndEditingTheFirstOccurrenceKeepsTheRootId() {
        long id = create("2026-09-12", "MONTHLY", 1, null, 100, null);
        ExpenseResponse changed = replace(
                id, "2026-10-12", "THIS_AND_FUTURE", body("2026-10-12", 200, null, recurrence("WEEKLY", 1, null)));
        assertThat(changed.recurrence().anchorDate()).isEqualTo(LocalDate.of(2026, 10, 12));
        assertThat(detail(id, "2026-10-19").amount()).isEqualTo(200);
        ExpenseResponse first = replace(
                id,
                "2026-09-12",
                "THIS_AND_FUTURE",
                body("2026-09-12", 300, null, recurrence("DAILY", 5, "2026-09-22")));
        assertThat(first.expenseId()).isEqualTo(id);
        assertThat(monthly("2026-09").items()).hasSize(3);
        assertThat(monthly("2026-10").items()).isEmpty();
        assertThat(expenseRepository.findActiveSeries(id))
                .singleElement()
                .satisfies(rule -> assertThat(rule.getExpenseId()).isEqualTo(id));
    }

    @Test
    void futureDeleteIncludesTheSelectedDateAndAllLaterSplits() {
        long id = create("2026-09-12", "MONTHLY", 1, null, 100, null);
        replace(id, "2026-12-12", "THIS_AND_FUTURE", body("2026-12-12", 200, null, recurrence("MONTHLY", 1, null)));
        replace(id, "2027-02-12", "THIS_OCCURRENCE", body("2027-02-12", 900, null, null));
        remove(id, "2026-11-12", "THIS_AND_FUTURE");
        assertThat(detail(id, "2026-10-12").amount()).isEqualTo(100);
        assertThat(detail(id, "2026-10-12").recurrence().endDate()).isEqualTo(LocalDate.of(2026, 11, 11));
        failure(() -> detail(id, "2026-11-12"), ErrorCode.EXPENSE_NOT_FOUND);
        assertThat(monthly("2027-02").items()).isEmpty();
        assertThat(exception(id, "2027-02-12").isDeleted()).isTrue();
        remove(id, "2026-09-12", "THIS_AND_FUTURE");
        assertThat(monthly("2026-09").items()).isEmpty();
        assertThat(expenseRepository.findRootLocation(id)).isEmpty();
    }

    @Test
    void validatesTypeRecurrenceAndOccurrenceParameters() {
        failure(() -> create("2026-09-11", "MONTHLY", 1, null, 100, null), ErrorCode.EXPENSE_RECURRENCE_START_IN_PAST);
        failure(() -> create("2026-09-12", "YEARLY", 1, "2026-09-11", 100, null), ErrorCode.EXPENSE_RECURRENCE_INVALID);
        failure(
                () -> expenseUseCase.create(
                        actorId,
                        new CreateExpenseCommand(ExternalExpenseType.RECURRING, body("2026-09-12", 100, null, null))),
                ErrorCode.REQUEST_BODY_INVALID);
        failure(
                () -> expenseUseCase.create(
                        actorId,
                        new CreateExpenseCommand(
                                ExternalExpenseType.ONCE,
                                body("2026-09-12", 100, null, recurrence("MONTHLY", 1, null)))),
                ErrorCode.REQUEST_BODY_INVALID);
        long id = create("2026-09-12", "YEARLY", 1, null, 100, null);
        failure(() -> expenseUseCase.getExpense(actorId, id, null), ErrorCode.QUERY_PARAM_INVALID);
        failure(
                () -> expenseUseCase.delete(actorId, id, LocalDate.of(2026, 9, 12), null),
                ErrorCode.QUERY_PARAM_INVALID);
        failure(() -> detail(id, "2026-09-13"), ErrorCode.EXPENSE_NOT_FOUND);
        failure(
                () -> replace(
                        id,
                        "2026-09-12",
                        "THIS_OCCURRENCE",
                        body("2026-09-12", 200, null, recurrence("YEARLY", 1, null))),
                ErrorCode.REQUEST_BODY_INVALID);
        failure(
                () -> replace(id, "2026-09-12", "THIS_AND_FUTURE", body("2026-09-12", 200, null, null)),
                ErrorCode.REQUEST_BODY_INVALID);
        failure(
                () -> replace(id, "2026-09-12", "THIS_OCCURRENCE", body("2026-09-13", 200, null, null)),
                ErrorCode.EXPENSE_RECURRING_LOCATION_IMMUTABLE);
        failure(
                () -> replace(id, "2026-09-12", "THIS_OCCURRENCE", body("2026-09-12", 200, roomId, null)),
                ErrorCode.EXPENSE_RECURRING_LOCATION_IMMUTABLE);
    }

    @Test
    void enforcesOwnershipOnReadWriteAndCreation() {
        long id = create("2026-09-12", "MONTHLY", 1, null, 100, null);
        actorId = createUser().getUserId();
        assertThat(monthly("2026-09").items()).isEmpty();
        failure(() -> detail(id, "2026-09-12"), ErrorCode.EXPENSE_FORBIDDEN);
        failure(
                () -> replace(id, "2026-09-12", "THIS_OCCURRENCE", body("2026-09-12", 200, null, null)),
                ErrorCode.EXPENSE_FORBIDDEN);
        failure(() -> remove(id, "2026-09-12", "THIS_AND_FUTURE"), ErrorCode.EXPENSE_FORBIDDEN);
        failure(() -> create("2026-09-12", "MONTHLY", 1, null, 100, null), ErrorCode.PROPERTY_FORBIDDEN);
    }

    @Test
    void deletingPropertyPreservesTodayAndHistoryAndPreventsReopeningFutureOccurrences() {
        propertyRepository.save(Property.builder().userId(userId).name("다른 건물").build());
        long id = create("2026-09-12", "DAILY", 1, null, 100, roomId);
        long future = create("2026-09-20", "MONTHLY", 1, null, 200, null);
        replace(id, "2026-09-13", "THIS_OCCURRENCE", body("2026-09-13", 999, roomId, null));
        propertyRemover.remove(userId, propertyId);
        ExpenseListResponse month = monthly("2026-09");
        assertThat(month.items()).hasSize(1);
        assertThat(month.summary().amount()).isEqualTo(100);
        assertThat(month.scheduledSummary().amount()).isZero();
        assertThat(detail(id, "2026-09-12").propertyName()).isEqualTo("공덕빌라");
        assertThat(detail(id, "2026-09-12").roomName()).isEqualTo("302");
        assertThat(exception(id, "2026-09-13").isDeleted()).isTrue();
        assertThat(expenseRepository.findRootLocation(future)).isEmpty();
        replace(
                id,
                "2026-09-12",
                "THIS_AND_FUTURE",
                body("2026-09-12", 200, roomId, recurrence("DAILY", 1, "2026-09-12")));
        failure(
                () -> replace(
                        id,
                        "2026-09-12",
                        "THIS_AND_FUTURE",
                        body("2026-09-12", 200, roomId, recurrence("DAILY", 1, null))),
                ErrorCode.EXPENSE_RECURRENCE_INVALID);
        failure(() -> create("2026-09-12", "MONTHLY", 1, null, 100, null), ErrorCode.PROPERTY_NOT_FOUND);
    }

    @Test
    void deletingRoomEndsOnlyItsRecurringExpenses() {
        long roomExpense = create("2026-09-12", "DAILY", 1, null, 100, roomId);
        long buildingExpense = create("2026-09-12", "DAILY", 1, null, 200, null);
        roomManager.deleteRoom(userId, roomId);
        assertThat(detail(roomExpense, "2026-09-12").amount()).isEqualTo(100);
        failure(() -> detail(roomExpense, "2026-09-13"), ErrorCode.EXPENSE_NOT_FOUND);
        assertThat(detail(buildingExpense, "2026-09-13").amount()).isEqualTo(200);
    }

    @Test
    void deletingParkingContractEndsTheDedicatedRoomsRecurringExpenses() {
        Long parkingRoom =
                roomRepository.save(Room.forParking(userId, propertyId)).getRoomId();
        Tenant tenant = tenantRepository.save(Tenant.builder()
                .userId(userId)
                .propertyId(propertyId)
                .roomId(parkingRoom)
                .contractType(ContractType.PARKING)
                .name("주차 이용자")
                .phone("010-1234-5678")
                .rentPrice(100000L)
                .depositAmount(0L)
                .paymentDay(12)
                .startDate(LocalDate.of(2026, 9, 12))
                .build());
        long id = create("2026-09-12", "DAILY", 1, null, 100, parkingRoom);
        tenantRemover.remove(userId, tenant.getTenantId());
        assertThat(roomRepository.findById(parkingRoom).orElseThrow().isDeleted())
                .isTrue();
        assertThat(detail(id, "2026-09-12").amount()).isEqualTo(100);
        failure(() -> detail(id, "2026-09-13"), ErrorCode.EXPENSE_NOT_FOUND);
    }

    @Test
    void usesOneIdSpaceAndStoredTypeForBothExpenses() {
        long id = create("2026-09-12", "MONTHLY", 1, null, 100, null);
        long onceId = createOnce("2026-09-12", 50, null);
        assertThat(onceId).isNotEqualTo(id);
        ExpenseResponse once = expenseUseCase.getExpense(actorId, onceId, null);
        assertThat(once.type()).isEqualTo(ExternalExpenseType.ONCE);
        assertThat(once.amount()).isEqualTo(50);
        assertThat(detail(id, "2026-09-12").expenseId()).isEqualTo(id);
        assertThat(detail(id, "2026-09-12").type()).isEqualTo(ExternalExpenseType.RECURRING);
        failure(() -> expenseUseCase.getExpense(actorId, id, null), ErrorCode.QUERY_PARAM_INVALID);
        failure(() -> detail(onceId, "2026-09-12"), ErrorCode.QUERY_PARAM_INVALID);
        assertThat(replace(
                                id,
                                "2026-10-12",
                                "THIS_AND_FUTURE",
                                body("2026-10-12", 200, null, recurrence("MONTHLY", 1, null)))
                        .expenseId())
                .isEqualTo(id);
        long splitId = expenseRepository.findActiveSeries(id).stream()
                .filter(rule -> rule.getRecurrenceRootId() != null)
                .findFirst()
                .orElseThrow()
                .getExpenseId();
        failure(() -> detail(splitId, "2026-10-12"), ErrorCode.EXPENSE_NOT_FOUND);
        expenseUseCase.delete(actorId, onceId, null, null);
        assertThat(detail(id, "2026-09-12").amount()).isEqualTo(100);
    }

    @Test
    void includesUnassignedExpensesInGlobalTotalsAndExcludesThemFromPropertyTotals() {
        Long originalProperty = propertyId;
        propertyId = null;
        createOnce("2026-09-12", 30, null);
        long id = create("2026-09-12", "DAILY", 1, "2026-09-13", 100, null);
        assertThat(detail(id, "2026-09-12").propertyId()).isNull();
        assertThat(detail(id, "2026-09-12").propertyName()).isNull();
        assertThat(monthly("2026-09").summary().amount()).isEqualTo(130);
        assertThat(monthly("2026-09").scheduledSummary().amount()).isEqualTo(100);
        assertThat(list("2026-09", originalProperty, null, null, 0, 20).items()).isEmpty();
        assertThat(rentalQueryUseCase
                        .getSummary(actorId, YearMonth.of(2026, 9), null, 6)
                        .current()
                        .expense()
                        .amount())
                .isEqualTo(130);
        assertThat(rentalQueryUseCase
                        .getSummary(actorId, YearMonth.of(2026, 9), originalProperty, 6)
                        .current()
                        .expense()
                        .amount())
                .isZero();
        actorId = createUser().getUserId();
        failure(() -> detail(id, "2026-09-12"), ErrorCode.EXPENSE_FORBIDDEN);
    }

    @Test
    void editsUnassignedRecurrencesAndKeepsThemIndependentOfPropertyDeletion() {
        Long originalProperty = propertyId;
        propertyRepository.save(Property.builder().userId(userId).name("다른 건물").build());
        propertyId = null;
        long id = create("2026-09-12", "MONTHLY", 1, null, 100, null);
        propertyRemover.remove(userId, originalProperty);
        assertThat(replace(
                                id,
                                "2026-10-12",
                                "THIS_AND_FUTURE",
                                body("2026-10-12", 200, null, recurrence("MONTHLY", 1, null)))
                        .amount())
                .isEqualTo(200);
        assertThat(replace(id, "2026-11-12", "THIS_OCCURRENCE", body("2026-11-12", 300, null, null))
                        .amount())
                .isEqualTo(300);
        remove(id, "2026-12-12", "THIS_AND_FUTURE");
        failure(() -> detail(id, "2027-01-12"), ErrorCode.EXPENSE_NOT_FOUND);
        entityManager.flush();
        entityManager.clear();
        rentalLifecycle.deleteForUser(userId);
        assertThat(expenseRepository.findRootLocation(id)).isEmpty();
        assertThat(exception(id, "2026-11-12").isDeleted()).isTrue();
    }

    @Test
    void clearsOneTimePropertyAndRejectsRoomWithoutProperty() {
        long id = createOnce("2026-09-12", 100, roomId);
        propertyId = null;
        ExpenseResponse cleared = expenseUseCase.replace(actorId, id, null, null, body("2026-09-12", 100, null, null));
        assertThat(cleared.propertyId()).isNull();
        assertThat(cleared.roomId()).isNull();
        for (ExternalExpenseType type : ExternalExpenseType.values()) {
            SaveExpenseCommand input = body(
                    "2026-09-12",
                    100,
                    roomId,
                    type == ExternalExpenseType.ONCE ? null : recurrence("MONTHLY", 1, null));
            failure(
                    () -> expenseUseCase.create(actorId, new CreateExpenseCommand(type, input)),
                    ErrorCode.REQUEST_BODY_INVALID);
        }
        long recurringId = create("2026-09-12", "MONTHLY", 1, null, 100, null);
        SaveExpenseCommand input = body("2026-09-12", 100, null, null);
        assertThat(replace(
                                recurringId,
                                "2026-09-12",
                                "THIS_OCCURRENCE",
                                titled(input, ExternalExpenseCategory.UTILITIES, "청소"))
                        .title())
                .isEqualTo("청소");
        assertThat(replace(
                                recurringId,
                                "2026-09-12",
                                "THIS_OCCURRENCE",
                                titled(input, ExternalExpenseCategory.UTILITIES, null))
                        .title())
                .isNull();
        assertThat(exception(recurringId, "2026-09-12").getOverrideAmount()).isEqualTo(100);
        assertThat(exception(recurringId, "2026-09-12").getOverrideCategory()).isNotNull();
        assertThat(exception(recurringId, "2026-09-12").getOverrideTitle()).isNull();
    }

    @Test
    void movingParkingRoomEndsTheOldPropertySeriesAndDoesNotAllowExtendingIt() {
        Long parkingRoom =
                roomRepository.save(Room.forParking(userId, propertyId)).getRoomId();
        Long target = propertyRepository
                .save(Property.builder().userId(userId).name("새 건물").build())
                .getPropertyId();
        long id = create("2026-09-12", "DAILY", 1, null, 100, parkingRoom);
        roomManager.moveParkingRoom(userId, parkingRoom, target);
        assertThat(detail(id, "2026-09-12").propertyId()).isEqualTo(propertyId);
        failure(() -> detail(id, "2026-09-13"), ErrorCode.EXPENSE_NOT_FOUND);
        failure(
                () -> replace(
                        id,
                        "2026-09-12",
                        "THIS_AND_FUTURE",
                        body("2026-09-12", 200, parkingRoom, recurrence("DAILY", 1, null))),
                ErrorCode.EXPENSE_RECURRENCE_INVALID);
    }

    @Test
    void withdrawalDeletesOwnedRulesAndExceptionsIncludingDeletedRootsButLeavesOtherOwnersUntouched() {
        long id = create("2026-09-12", "MONTHLY", 1, null, 100, null);
        long deletedRoot = create("2026-09-12", "MONTHLY", 1, null, 100, null);
        replace(id, "2026-10-12", "THIS_OCCURRENCE", body("2026-10-12", 999, null, null));
        remove(deletedRoot, "2026-10-12", "THIS_OCCURRENCE");
        expenseRepository.findById(deletedRoot).orElseThrow().markDeleted(LocalDateTime.now(clock));
        Long owner = userId;
        userId = createUser().getUserId();
        actorId = userId;
        propertyId = propertyRepository
                .save(Property.builder().userId(userId).name("타인 건물").build())
                .getPropertyId();
        long other = create("2026-09-12", "MONTHLY", 1, null, 500, null);
        remove(other, "2026-10-12", "THIS_OCCURRENCE");
        entityManager.flush();
        entityManager.clear();
        rentalLifecycle.deleteForUser(owner);
        rentalLifecycle.deleteForUser(createUser().getUserId());
        assertThat(expenseRepository.findById(id).orElseThrow().isDeleted()).isTrue();
        assertThat(exception(id, "2026-10-12").isDeleted()).isTrue();
        assertThat(exception(deletedRoot, "2026-10-12").isDeleted()).isTrue();
        assertThat(expenseRepository.findRootLocation(other)).isPresent();
        assertThat(exception(other, "2026-10-12").isDeleted()).isFalse();
    }

    private void today(String date) {
        willReturn(SEOUL).given(clock).getZone();
        willReturn(LocalDate.parse(date).atStartOfDay(SEOUL).toInstant())
                .given(clock)
                .instant();
    }

    private User createUser() {
        return userRepository.save(User.builder()
                .email(UUID.randomUUID() + "@example.com")
                .provider(OAuthProvider.GOOGLE)
                .userStatus(UserStatus.VERIFIED)
                .build());
    }

    private ExpenseListResponse monthly(String month) {
        return list(month, null, null, null, 0, 20);
    }

    private ExpenseListResponse list(
            String month,
            Long property,
            ExternalExpenseCategory category,
            ExternalExpenseType type,
            int page,
            int size) {
        return expenseUseCase.getExpenses(
                actorId, YearMonth.parse(month), property, category, type, null, null, new PageQuery(page, size));
    }

    private ExpenseResponse detail(long id, String date) {
        return expenseUseCase.getExpense(actorId, id, LocalDate.parse(date));
    }

    private ExpenseResponse replace(long id, String date, String scope, SaveExpenseCommand command) {
        return expenseUseCase.replace(actorId, id, LocalDate.parse(date), ExternalExpenseScope.valueOf(scope), command);
    }

    private void remove(long id, String date, String scope) {
        expenseUseCase.delete(actorId, id, LocalDate.parse(date), ExternalExpenseScope.valueOf(scope));
    }

    private long create(String date, String unit, int interval, String endDate, long amount, Long room) {
        return expenseUseCase.create(
                actorId,
                new CreateExpenseCommand(
                        ExternalExpenseType.RECURRING, body(date, amount, room, recurrence(unit, interval, endDate))));
    }

    private long createOnce(String date, long amount, Long room) {
        return expenseUseCase.create(
                actorId, new CreateExpenseCommand(ExternalExpenseType.ONCE, body(date, amount, room, null)));
    }

    private ExpenseException exception(long id, String date) {
        return exceptionRepository
                .findByRecurrenceRootIdAndScheduledDate(id, LocalDate.parse(date))
                .orElseThrow();
    }

    private SaveExpenseCommand body(String date, long amount, Long room, RecurrenceCommand recurrence) {
        return new SaveExpenseCommand(
                propertyId, room, amount, LocalDate.parse(date), ExternalExpenseCategory.UTILITIES, null, recurrence);
    }

    private SaveExpenseCommand titled(SaveExpenseCommand command, ExternalExpenseCategory category, String title) {
        return new SaveExpenseCommand(
                command.propertyId(),
                command.roomId(),
                command.amount(),
                command.spentAt(),
                category,
                title,
                command.recurrence());
    }

    private RecurrenceCommand recurrence(String unit, int interval, String end) {
        return new RecurrenceCommand(
                ExternalRecurrenceFrequency.valueOf(unit), interval, end == null ? null : LocalDate.parse(end));
    }

    private void failure(Runnable action, ErrorCode errorCode) {
        assertThatThrownBy(action::run)
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(errorCode);
    }
}

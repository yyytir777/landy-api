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
import com.landy.core.rental.expense.domain.entity.Expense;
import com.landy.core.rental.expense.domain.type.ExpenseCategory;
import com.landy.core.rental.expense.infra.persistence.ExpenseRepository;
import com.landy.core.rental.implementation.RentalUserDataLifecycle;
import com.landy.core.rental.property.domain.entity.Property;
import com.landy.core.rental.property.infra.persistence.PropertyRepository;
import com.landy.core.rental.room.domain.entity.Room;
import com.landy.core.rental.room.infra.persistence.RoomRepository;
import com.landy.core.user.domain.entity.User;
import com.landy.core.user.domain.type.OAuthProvider;
import com.landy.core.user.domain.type.UserStatus;
import com.landy.core.user.infra.persistence.UserRepository;
import com.landy.usecases.global.application.query.PageQuery;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;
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

/** 실제 저장소로 지출 합계·소유권·삭제 이력·정기 회차의 상세 일치와 탈퇴 정리를 검증한다. */
@SpringBootTest(
        classes = CoreIntegrationTestApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = "spring.config.import=classpath:landy-runtime.yml,classpath:landy-test.yml")
@ActiveProfiles({"test", "core-integration-test"})
@Transactional
class ExpensePersistenceIntegrationTest {

    @Autowired
    private ExpenseUseCase expenseUseCase;

    @Autowired
    private ExpenseRepository expenses;

    @Autowired
    private PropertyRepository properties;

    @Autowired
    private RoomRepository rooms;

    @Autowired
    private UserRepository users;

    @Autowired
    private RentalUserDataLifecycle rentalUserDataLifecycle;

    @Autowired
    private EntityManager entityManager;

    @MockitoBean
    private Clock clock;

    private Long userId;
    private Long propertyId;
    private Long roomId;

    @BeforeEach
    void setUp() {
        ZoneId zone = ZoneId.of("Asia/Seoul");
        willReturn(zone).given(clock).getZone();
        willReturn(LocalDate.of(2026, 9, 12).atStartOfDay(zone).toInstant())
                .given(clock)
                .instant();
        User user = users.save(User.builder()
                .email(UUID.randomUUID() + "@example.com")
                .provider(OAuthProvider.GOOGLE)
                .userStatus(UserStatus.VERIFIED)
                .build());
        userId = user.getUserId();
        propertyId = properties.save(Property.create(userId, "공덕빌라", null)).getPropertyId();
        roomId = rooms.save(Room.builder()
                        .userId(userId)
                        .propertyId(propertyId)
                        .name("302")
                        .build())
                .getRoomId();
    }

    @Test
    void crudKeepsFullTotalsWhilePagingAndClearsOptionalFields() {
        Long first = create(210000L, "2026-09-11", ExternalExpenseCategory.REPAIR_MAINTENANCE, "한강설비", roomId);
        Long second = create(120000L, "2026-09-11", ExternalExpenseCategory.OTHER, null, null);
        create(90000L, "2026-08-31", ExternalExpenseCategory.UTILITIES, null, null);
        ExpenseResponse detail = expenseUseCase.getExpense(userId, first, null);
        assertThat(detail.title()).isEqualTo("한강설비");
        assertThat(detail.propertyName()).isEqualTo("공덕빌라");
        assertThat(detail.roomName()).isEqualTo("302");
        ExpenseListResponse firstPage = month("2026-09", 0, 1);
        assertThat(firstPage.items())
                .singleElement()
                .satisfies(item -> assertThat(item.expenseId()).isEqualTo(second));
        assertThat(firstPage.summary().amount()).isEqualTo(330000L);
        assertThat(firstPage.summary().count()).isEqualTo(2L);
        assertThat(firstPage.summary().categories()).hasSize(8);
        assertThat(firstPage.hasNext()).isTrue();
        ExpenseListResponse secondPage = month("2026-09", 1, 1);
        assertThat(secondPage.items()).singleElement().satisfies(item -> {
            assertThat(item.expenseId()).isEqualTo(first);
            assertThat(item.propertyName()).isEqualTo("공덕빌라");
            assertThat(item.roomName()).isEqualTo("302");
        });
        assertThat(secondPage.hasNext()).isFalse();
        ExpenseResponse updated = expenseUseCase.replace(
                userId,
                first,
                null,
                null,
                command(propertyId, 80000L, "2026-09-12", ExternalExpenseCategory.UTILITIES, null, null));
        assertThat(updated.title()).isNull();
        assertThat(updated.roomId()).isNull();
        assertThat(month("2026-09", 0, 100).summary().amount()).isEqualTo(200000L);
        expenseUseCase.delete(userId, first, null, null);
        assertThat(month("2026-09", 0, 100).summary().amount()).isEqualTo(120000L);
        assertThat(expenses.findById(first).orElseThrow().isDeleted()).isTrue();
        assertBusinessError(() -> expenseUseCase.getExpense(userId, first, null), ErrorCode.EXPENSE_NOT_FOUND);
        assertBusinessError(
                () -> expenseUseCase.replace(
                        userId,
                        first,
                        null,
                        null,
                        command(propertyId, 1L, "2026-09-12", ExternalExpenseCategory.OTHER, null, null)),
                ErrorCode.EXPENSE_NOT_FOUND);
    }

    @Test
    void taxWithoutPropertyIsIncludedInFilteredFullTotals() {
        expenseUseCase.create(
                userId,
                new CreateExpenseCommand(
                        ExternalExpenseType.ONCE,
                        command(null, 300000L, "2026-09-12", ExternalExpenseCategory.TAX, "종합소득세", null)));
        create(100000L, "2026-09-12", ExternalExpenseCategory.OTHER, null, null);
        ExpenseListResponse result = expenseUseCase.getExpenses(
                userId,
                YearMonth.of(2026, 9),
                null,
                ExternalExpenseCategory.TAX,
                null,
                null,
                null,
                new PageQuery(0, 100));
        assertThat(result.items())
                .singleElement()
                .satisfies(item -> assertThat(item.propertyId()).isNull());
        assertThat(result.summary().amount()).isEqualTo(300000L);
        assertThat(result.summary().amountOf(ExternalExpenseCategory.TAX)).isEqualTo(300000L);
    }

    @Test
    void ownershipAndRoomMembershipProtectEveryOperation() {
        Long stranger = users.save(User.builder()
                        .email(UUID.randomUUID() + "@example.com")
                        .provider(OAuthProvider.GOOGLE)
                        .userStatus(UserStatus.VERIFIED)
                        .build())
                .getUserId();
        Long foreignProperty =
                properties.save(Property.create(stranger, "타인 건물", null)).getPropertyId();
        Expense foreign = expenses.save(Expense.builder()
                .userId(stranger)
                .propertyId(foreignProperty)
                .amount(700000L)
                .spentAt(LocalDate.of(2026, 9, 10))
                .category(ExpenseCategory.OTHER)
                .build());
        Long otherProperty =
                properties.save(Property.create(userId, "다른 건물", null)).getPropertyId();
        assertBusinessError(
                () -> expenseUseCase.getExpense(userId, foreign.getExpenseId(), null), ErrorCode.EXPENSE_FORBIDDEN);
        assertBusinessError(() -> expenseUseCase.getExpense(userId, 999999L, null), ErrorCode.EXPENSE_NOT_FOUND);
        assertBusinessError(
                () -> expenseUseCase.getExpenses(
                        userId, YearMonth.of(2026, 9), foreignProperty, null, null, null, null, new PageQuery(0, 100)),
                ErrorCode.PROPERTY_FORBIDDEN);
        assertBusinessError(
                () -> expenseUseCase.create(
                        userId,
                        new CreateExpenseCommand(
                                ExternalExpenseType.ONCE,
                                command(
                                        foreignProperty,
                                        100L,
                                        "2026-09-12",
                                        ExternalExpenseCategory.OTHER,
                                        null,
                                        null))),
                ErrorCode.PROPERTY_FORBIDDEN);
        assertBusinessError(
                () -> expenseUseCase.create(
                        userId,
                        new CreateExpenseCommand(
                                ExternalExpenseType.ONCE,
                                command(
                                        otherProperty,
                                        100L,
                                        "2026-09-12",
                                        ExternalExpenseCategory.OTHER,
                                        null,
                                        roomId))),
                ErrorCode.EXPENSE_ROOM_MISMATCH);
        assertBusinessError(
                () -> expenseUseCase.replace(
                        userId,
                        foreign.getExpenseId(),
                        null,
                        null,
                        command(propertyId, 100L, "2026-09-12", ExternalExpenseCategory.OTHER, null, null)),
                ErrorCode.EXPENSE_FORBIDDEN);
        assertBusinessError(
                () -> expenseUseCase.delete(userId, foreign.getExpenseId(), null, null), ErrorCode.EXPENSE_FORBIDDEN);
        assertThat(month("2026-09", 0, 100).summary().amount()).isZero();
    }

    @Test
    void deletedParentLinksRemainReadableButCannotBeNewlyAssigned() {
        Long expenseId = create(100L, "2026-08-05", ExternalExpenseCategory.OTHER, "점검", roomId);
        properties.findById(propertyId).orElseThrow().markDeleted(LocalDateTime.now(clock));
        rooms.findById(roomId).orElseThrow().markDeleted(LocalDateTime.now(clock));
        ExpenseResponse historical = expenseUseCase.getExpense(userId, expenseId, null);
        assertThat(historical.propertyName()).isEqualTo("공덕빌라");
        assertThat(historical.roomName()).isEqualTo("302");
        ExpenseResponse updated = expenseUseCase.replace(
                userId,
                expenseId,
                null,
                null,
                command(propertyId, 200L, "2026-08-05", ExternalExpenseCategory.OTHER, null, roomId));
        assertThat(updated.propertyName()).isEqualTo("공덕빌라");
        assertThat(updated.roomName()).isEqualTo("302");
        ExpenseListResponse result = expenseUseCase.getExpenses(
                userId, YearMonth.of(2026, 8), propertyId, null, null, null, null, new PageQuery(0, 100));
        assertThat(result.summary().amount()).isEqualTo(200L);
        assertBusinessError(
                () -> create(200L, "2026-09-12", ExternalExpenseCategory.OTHER, null, null),
                ErrorCode.PROPERTY_NOT_FOUND);
    }

    @Test
    void withdrawalSoftDeletesOnlyOwnersRowsAndIsSafeWithNoRows() {
        Long owned = create(100L, "2026-09-12", ExternalExpenseCategory.OTHER, null, null);
        Long foreignId = expenses.saveAndFlush(Expense.builder()
                        .userId(userId + 1000L)
                        .propertyId(propertyId)
                        .amount(200L)
                        .spentAt(LocalDate.of(2026, 9, 12))
                        .category(ExpenseCategory.OTHER)
                        .build())
                .getExpenseId();
        rentalUserDataLifecycle.deleteForUser(userId);
        entityManager.clear();
        assertThat(expenses.findById(owned).orElseThrow().isDeleted()).isTrue();
        assertThat(expenses.findById(foreignId).orElseThrow().isDeleted()).isFalse();
        rentalUserDataLifecycle.deleteForUser(userId);
    }

    @Test
    void categoryAndInclusiveDateRangeApplyToItemsAndFullTotals() {
        Long first = create(100L, "2026-08-12", ExternalExpenseCategory.REPAIR_MAINTENANCE, "시작일", null);
        Long last = create(200L, "2026-09-01", ExternalExpenseCategory.REPAIR_MAINTENANCE, "종료일", null);
        create(900L, "2026-08-11", ExternalExpenseCategory.REPAIR_MAINTENANCE, null, null);
        create(900L, "2026-09-02", ExternalExpenseCategory.REPAIR_MAINTENANCE, null, null);
        create(800L, "2026-08-20", ExternalExpenseCategory.OTHER, null, null);
        Long deleted = create(700L, "2026-08-20", ExternalExpenseCategory.REPAIR_MAINTENANCE, null, null);
        expenseUseCase.delete(userId, deleted, null, null);
        Long otherProperty =
                properties.save(Property.create(userId, "다른 건물", null)).getPropertyId();
        expenseUseCase.create(
                userId,
                new CreateExpenseCommand(
                        ExternalExpenseType.ONCE,
                        command(
                                otherProperty,
                                300L,
                                "2026-08-20",
                                ExternalExpenseCategory.REPAIR_MAINTENANCE,
                                null,
                                null)));
        for (int page = 0; page < 2; page++) {
            ExpenseListResponse result = range(propertyId, page, 1);
            Long expectedId = page == 0 ? last : first;
            assertThat(result.items())
                    .singleElement()
                    .satisfies(item -> assertThat(item.expenseId()).isEqualTo(expectedId));
            assertThat(result.summary().amount()).isEqualTo(300L);
            assertThat(result.summary().count()).isEqualTo(2L);
            assertThat(result.summary().amountOf(ExternalExpenseCategory.TAX)).isZero();
            assertThat(result.hasNext()).isEqualTo(page == 0);
        }
        assertThat(range(null, 0, 100).summary().amount()).isEqualTo(600L);
        ExpenseListResponse sameDate = expenseUseCase.getExpenses(
                userId,
                null,
                null,
                null,
                null,
                LocalDate.of(2026, 8, 12),
                LocalDate.of(2026, 8, 12),
                new PageQuery(0, 100));
        assertThat(sameDate.summary().amount()).isEqualTo(100L);
    }

    @Test
    void futureMonthUsesMonthEndAndIncompleteMixedOrInvalidRangesAreRejected() {
        assertThat(month("2026-10", 0, 100).to()).isEqualTo(LocalDate.of(2026, 10, 31));
        assertBusinessError(
                () -> expenseUseCase.getExpenses(userId, null, null, null, null, null, null, new PageQuery(0, 100)),
                ErrorCode.QUERY_PARAM_INVALID);
        assertBusinessError(
                () -> expenseUseCase.getExpenses(
                        userId, null, null, null, null, LocalDate.of(2026, 8, 1), null, new PageQuery(0, 100)),
                ErrorCode.QUERY_PARAM_INVALID);
        assertBusinessError(
                () -> expenseUseCase.getExpenses(
                        userId,
                        YearMonth.of(2026, 8),
                        null,
                        null,
                        null,
                        LocalDate.of(2026, 8, 1),
                        LocalDate.of(2026, 8, 12),
                        new PageQuery(0, 100)),
                ErrorCode.QUERY_PARAM_INVALID);
        assertBusinessError(
                () -> expenseUseCase.getExpenses(
                        userId,
                        null,
                        null,
                        null,
                        null,
                        LocalDate.of(2026, 8, 12),
                        LocalDate.of(2026, 8, 1),
                        new PageQuery(0, 100)),
                ErrorCode.EXPENSE_DATE_RANGE_INVALID);
        assertBusinessError(
                () -> expenseUseCase.getExpenses(
                        userId,
                        null,
                        null,
                        null,
                        null,
                        LocalDate.of(2025, 9, 1),
                        LocalDate.of(2026, 9, 13),
                        new PageQuery(0, 100)),
                ErrorCode.EXPENSE_DATE_RANGE_INVALID);
    }

    @Test
    void monthlyItemsOpenByOwnUnifiedIdAndDateWithSplitsAndOverridesApplied() {
        create(50L, "2026-09-12", ExternalExpenseCategory.OTHER, "부품", null);
        RecurrenceCommand recurrence = new RecurrenceCommand(ExternalRecurrenceFrequency.DAILY, 3, null);
        SaveExpenseCommand initial = new SaveExpenseCommand(
                propertyId, null, 100L, LocalDate.of(2026, 9, 12), ExternalExpenseCategory.CLEANING, null, recurrence);
        Long recurringId =
                expenseUseCase.create(userId, new CreateExpenseCommand(ExternalExpenseType.RECURRING, initial));
        SaveExpenseCommand future = new SaveExpenseCommand(
                propertyId,
                null,
                200L,
                LocalDate.of(2026, 9, 15),
                ExternalExpenseCategory.CLEANING,
                null,
                new RecurrenceCommand(ExternalRecurrenceFrequency.DAILY, 3, LocalDate.of(2026, 9, 21)));
        expenseUseCase.replace(
                userId, recurringId, LocalDate.of(2026, 9, 15), ExternalExpenseScope.THIS_AND_FUTURE, future);
        expenseUseCase.replace(
                userId,
                recurringId,
                LocalDate.of(2026, 9, 18),
                ExternalExpenseScope.THIS_OCCURRENCE,
                command(propertyId, 900L, "2026-09-18", ExternalExpenseCategory.OTHER, "대청소", null));
        expenseUseCase.delete(userId, recurringId, LocalDate.of(2026, 9, 21), ExternalExpenseScope.THIS_OCCURRENCE);
        ExpenseListResponse result = month("2026-09", 0, 100);
        assertThat(result.items()).hasSize(4);
        assertThat(result.items().get(0).amount()).isEqualTo(900L);
        assertThat(result.items().get(1).amount()).isEqualTo(200L);
        assertThat(result.summary().amount()).isEqualTo(150L);
        assertThat(result.scheduledSummary().amount()).isEqualTo(1100L);
        for (ExpenseResponse item : result.items()) {
            ExpenseResponse detail = expenseUseCase.getExpense(userId, item.expenseId(), item.scheduledDate());
            assertThat(detail).isEqualTo(item);
        }
    }

    @Test
    void invalidWriteTargetsNeverChangeExistingExpense() {
        Long expenseId = create(100L, "2026-09-12", ExternalExpenseCategory.OTHER, "원본", null);
        SaveExpenseCommand change = command(propertyId, 999L, "2026-09-12", ExternalExpenseCategory.OTHER, "변경", null);
        assertBusinessError(
                () -> expenseUseCase.replace(userId, null, null, null, change), ErrorCode.QUERY_PARAM_INVALID);
        assertBusinessError(() -> expenseUseCase.delete(userId, null, null, null), ErrorCode.QUERY_PARAM_INVALID);
        assertBusinessError(
                () -> expenseUseCase.replace(userId, 0L, null, null, change), ErrorCode.QUERY_PARAM_INVALID);
        assertBusinessError(
                () -> expenseUseCase.delete(userId, expenseId, LocalDate.of(2026, 9, 12), null),
                ErrorCode.QUERY_PARAM_INVALID);
        Expense actual = expenses.findById(expenseId).orElseThrow();
        assertThat(actual.isDeleted()).isFalse();
        assertThat(actual.getAmount()).isEqualTo(100L);
        assertThat(actual.getTitle()).isEqualTo("원본");
    }

    private Long create(long amount, String date, ExternalExpenseCategory category, String title, Long room) {
        SaveExpenseCommand command = command(propertyId, amount, date, category, title, room);
        return expenseUseCase.create(userId, new CreateExpenseCommand(ExternalExpenseType.ONCE, command));
    }

    private SaveExpenseCommand command(
            Long property, long amount, String date, ExternalExpenseCategory category, String title, Long room) {
        return new SaveExpenseCommand(property, room, amount, LocalDate.parse(date), category, title, null);
    }

    private ExpenseListResponse month(String month, int page, int size) {
        return expenseUseCase.getExpenses(
                userId, YearMonth.parse(month), null, null, null, null, null, new PageQuery(page, size));
    }

    private ExpenseListResponse range(Long property, int page, int size) {
        return expenseUseCase.getExpenses(
                userId,
                null,
                property,
                ExternalExpenseCategory.REPAIR_MAINTENANCE,
                null,
                LocalDate.of(2026, 8, 12),
                LocalDate.of(2026, 9, 1),
                new PageQuery(page, size));
    }

    private void assertBusinessError(
            org.assertj.core.api.ThrowableAssert.ThrowingCallable action, ErrorCode errorCode) {
        assertThatThrownBy(action)
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        exception -> assertThat(exception.getErrorCode()).isEqualTo(errorCode));
    }
}

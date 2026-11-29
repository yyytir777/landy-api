package com.landy.core.rental.expense.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import java.util.stream.IntStream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import com.landy.core.fixture.ExpenseFixture;
import com.landy.core.fixture.PropertyFixture;
import com.landy.core.fixture.RoomFixture;
import com.landy.core.rental.domain.vo.Money;
import com.landy.core.rental.expense.domain.entity.Expense;
import com.landy.core.rental.expense.domain.type.ExpenseCategory;
import com.landy.core.rental.expense.domain.type.RecurrenceFrequency;
import com.landy.core.rental.expense.implementation.ExpenseEntryReader;
import com.landy.core.rental.expense.implementation.ExpenseManager;
import com.landy.core.rental.expense.implementation.RecurringExpenseManager;
import com.landy.core.rental.expense.infra.persistence.ExpenseExceptionRepository;
import com.landy.core.rental.expense.infra.persistence.ExpenseRepository;
import com.landy.core.rental.property.domain.entity.Property;
import com.landy.core.rental.property.infra.persistence.PropertyRepository;
import com.landy.core.rental.room.domain.entity.Room;
import com.landy.core.rental.room.infra.persistence.RoomRepository;
import com.landy.usecases.global.application.query.PageQuery;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;
import com.landy.usecases.rental.expense.application.dto.CreateExpenseCommand;
import com.landy.usecases.rental.expense.application.dto.ExpenseListResponse;
import com.landy.usecases.rental.expense.application.dto.ExpenseResponse;
import com.landy.usecases.rental.expense.application.dto.SaveExpenseCommand;
import com.landy.usecases.rental.expense.application.type.ExternalExpenseCategory;
import com.landy.usecases.rental.expense.application.type.ExternalExpenseType;

@ExtendWith(MockitoExtension.class)
class ExpenseServiceTest {

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private static final LocalDate TODAY = LocalDate.of(2026, 9, 12);
    private static final LocalDateTime DELETED_AT = LocalDateTime.of(2026, 9, 1, 9, 0);

    @Mock
    private ExpenseRepository expenseRepository;

    @Mock
    private PropertyRepository propertyRepository;

    @Mock
    private RoomRepository roomRepository;

    private ExpenseManager expenseManager;

    @BeforeEach
    void setUp() {
        expenseManager = new ExpenseManager(
                expenseRepository,
                propertyRepository,
                roomRepository,
                Clock.fixed(TODAY.atTime(12, 0).atZone(SEOUL).toInstant(), SEOUL),
                mock(RecurringExpenseManager.class),
                new ExpenseEntryReader(
                        expenseRepository,
                        mock(ExpenseExceptionRepository.class),
                        propertyRepository,
                        roomRepository,
                        Clock.fixed(TODAY.atTime(12, 0).atZone(SEOUL).toInstant(), SEOUL)));
    }

    @Test
    @DisplayName("활성 건물·호실을 검증해 등록하되 건물 행을 잠그지 않고 제목 앞뒤 공백을 정리한다")
    void createsWithActiveParentsWithoutLockingProperty() {
        given(propertyRepository.findByPropertyIdAndDeletedAtIsNull(1L))
                .willReturn(Optional.of(property(1L, 1L, null)));
        given(roomRepository.findByRoomIdAndDeletedAtIsNull(30L)).willReturn(Optional.of(room(30L, 1L, 1L, "302")));
        given(expenseRepository.save(any())).willAnswer(invocation -> withId(invocation.getArgument(0), 100L));

        Long expenseId = expenseManager.create(
                1L,
                new CreateExpenseCommand(
                        ExternalExpenseType.ONCE,
                        request(1L, 30L, 210_000L, "2026-09-11", ExpenseCategory.REPAIR_MAINTENANCE, "  한강설비 ")));

        assertThat(expenseId).isEqualTo(100L);
        ArgumentCaptor<Expense> captor = ArgumentCaptor.forClass(Expense.class);
        verify(expenseRepository).save(captor.capture());
        assertThat(captor.getValue()).satisfies(expense -> {
            assertThat(expense.getUserId()).isEqualTo(1L);
            assertThat(expense.getPropertyId()).isEqualTo(1L);
            assertThat(expense.getRoomId()).isEqualTo(30L);
            assertThat(expense.getAmount()).isEqualTo(210_000L);
            assertThat(expense.getTitle()).isEqualTo("한강설비");
        });
        verify(propertyRepository, never()).findActiveByPropertyIdForUpdate(any());
    }

    @Test
    @DisplayName("요청 검증을 우회해 들어온 상한 초과 금액도 엔티티 진입점에서 저장 전에 거부한다")
    void rejectsAmountAboveUpperBoundBeforeSaving() {
        given(propertyRepository.findByPropertyIdAndDeletedAtIsNull(1L))
                .willReturn(Optional.of(property(1L, 1L, null)));

        assertThatThrownBy(() -> expenseManager.create(
                        1L,
                        new CreateExpenseCommand(
                                ExternalExpenseType.ONCE,
                                request(1L, null, Money.MAX_WON + 1, "2026-09-11", ExpenseCategory.OTHER, null))))
                .isInstanceOf(IllegalArgumentException.class);

        verify(expenseRepository, never()).save(any());
    }

    @Test
    @DisplayName("미래 지출일은 저장소를 읽기 전에 거부한다")
    void rejectsFutureSpentAt() {
        assertThatThrownBy(() -> expenseManager.create(
                        1L,
                        new CreateExpenseCommand(
                                ExternalExpenseType.ONCE,
                                request(1L, null, 100L, "2026-09-13", ExpenseCategory.OTHER, null))))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        exception ->
                                assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.EXPENSE_SPENT_AT_IN_FUTURE));
        verifyNoInteractions(expenseRepository, propertyRepository, roomRepository);
    }

    @Test
    @DisplayName("새 연결의 건물은 활성이고 본인 소유여야 한다")
    void rejectsDeletedOrForeignPropertyForNewLink() {
        given(propertyRepository.findByPropertyIdAndDeletedAtIsNull(1L)).willReturn(Optional.empty());
        given(propertyRepository.findByPropertyIdAndDeletedAtIsNull(2L))
                .willReturn(Optional.of(property(2L, 9L, null)));

        assertThatThrownBy(() -> expenseManager.create(
                        1L,
                        new CreateExpenseCommand(
                                ExternalExpenseType.ONCE,
                                request(1L, null, 100L, "2026-09-12", ExpenseCategory.OTHER, null))))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        exception -> assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.PROPERTY_NOT_FOUND));
        assertThatThrownBy(() -> expenseManager.create(
                        1L,
                        new CreateExpenseCommand(
                                ExternalExpenseType.ONCE,
                                request(2L, null, 100L, "2026-09-12", ExpenseCategory.OTHER, null))))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        exception -> assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.PROPERTY_FORBIDDEN));
        verifyNoInteractions(expenseRepository, roomRepository);
    }

    @Test
    @DisplayName("새 연결의 호실은 활성이고 본인 소유이며 요청한 건물에 속해야 한다")
    void rejectsDeletedForeignOrMismatchedRoomForNewLink() {
        given(propertyRepository.findByPropertyIdAndDeletedAtIsNull(1L))
                .willReturn(Optional.of(property(1L, 1L, null)));
        given(roomRepository.findByRoomIdAndDeletedAtIsNull(31L)).willReturn(Optional.empty());
        given(roomRepository.findByRoomIdAndDeletedAtIsNull(32L)).willReturn(Optional.of(room(32L, 1L, 9L, "타인")));
        given(roomRepository.findByRoomIdAndDeletedAtIsNull(33L)).willReturn(Optional.of(room(33L, 2L, 1L, "다른 건물")));

        assertThatThrownBy(() -> expenseManager.create(
                        1L,
                        new CreateExpenseCommand(
                                ExternalExpenseType.ONCE,
                                request(1L, 31L, 100L, "2026-09-12", ExpenseCategory.OTHER, null))))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        exception -> assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.ROOM_NOT_FOUND));
        assertThatThrownBy(() -> expenseManager.create(
                        1L,
                        new CreateExpenseCommand(
                                ExternalExpenseType.ONCE,
                                request(1L, 32L, 100L, "2026-09-12", ExpenseCategory.OTHER, null))))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        exception -> assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.ROOM_FORBIDDEN));
        assertThatThrownBy(() -> expenseManager.create(
                        1L,
                        new CreateExpenseCommand(
                                ExternalExpenseType.ONCE,
                                request(1L, 33L, 100L, "2026-09-12", ExpenseCategory.OTHER, null))))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        exception -> assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.EXPENSE_ROOM_MISMATCH));
        verifyNoInteractions(expenseRepository);
    }

    @Test
    @DisplayName("기존 연결을 유지하는 수정은 삭제된 건물에서도 허용하고 호실과 제목을 비운다")
    void replaceKeepsDeletedPropertyLinkAndClearsOptionalFields() {
        Expense existing = ExpenseFixture.builder()
                .expenseId(100L)
                .userId(1L)
                .propertyId(1L)
                .roomId(30L)
                .title("점검")
                .build();
        target(existing);
        given(expenseRepository.findActiveForUpdate(100L)).willReturn(Optional.of(existing));
        given(propertyRepository.findById(1L)).willReturn(Optional.of(property(1L, 1L, DELETED_AT)));

        ExpenseResponse response = expenseManager.replace(
                1L, 100L, null, null, request(1L, null, 200L, "2026-08-05", ExpenseCategory.OTHER, "   "));

        assertThat(response.propertyName()).isEqualTo("공덕빌라");
        assertThat(response.roomId()).isNull();
        assertThat(response.roomName()).isNull();
        assertThat(response.title()).isNull();
        assertThat(response.amount()).isEqualTo(200L);
        assertThat(response.spentAt()).isEqualTo(LocalDate.of(2026, 8, 5));
        verify(propertyRepository, never()).findByPropertyIdAndDeletedAtIsNull(any());
        verifyNoInteractions(roomRepository);
    }

    @Test
    @DisplayName("같은 건물 안에서 호실만 바꾸는 수정은 새 연결로 보고 활성 건물·호실을 다시 검증한다")
    void replaceValidatesNewRoomWithinSameProperty() {
        Expense existing = ExpenseFixture.builder()
                .expenseId(100L)
                .userId(1L)
                .propertyId(1L)
                .roomId(30L)
                .build();
        target(existing);
        given(expenseRepository.findActiveForUpdate(100L)).willReturn(Optional.of(existing));
        given(propertyRepository.findByPropertyIdAndDeletedAtIsNull(1L))
                .willReturn(Optional.of(property(1L, 1L, null)));
        given(roomRepository.findByRoomIdAndDeletedAtIsNull(31L)).willReturn(Optional.of(room(31L, 1L, 1L, "303")));

        ExpenseResponse response = expenseManager.replace(
                1L, 100L, null, null, request(1L, 31L, 200L, "2026-09-12", ExpenseCategory.CLEANING, "청소"));

        assertThat(response.roomId()).isEqualTo(31L);
        assertThat(response.roomName()).isEqualTo("303");
        assertThat(response.category()).isEqualTo(ExternalExpenseCategory.CLEANING);
        verify(propertyRepository, never()).findById(any());
    }

    @Test
    @DisplayName("없는 지출은 404, 타인 지출은 403으로 수정과 삭제를 거부한다")
    void rejectsMissingOrForeignExpenseOnUpdateAndDelete() {
        given(expenseRepository.findTarget(100L)).willReturn(Optional.empty());
        target(ExpenseFixture.builder().expenseId(101L).userId(9L).build());

        assertThatThrownBy(() -> expenseManager.delete(1L, 100L, null, null))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        exception -> assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.EXPENSE_NOT_FOUND));
        assertThatThrownBy(() -> expenseManager.replace(
                        1L, 101L, null, null, request(1L, null, 100L, "2026-09-12", ExpenseCategory.OTHER, null)))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        exception -> assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.EXPENSE_FORBIDDEN));
        verifyNoInteractions(propertyRepository, roomRepository);
    }

    @Test
    @DisplayName("삭제는 주입된 Clock의 시각으로 soft delete한다")
    void deleteMarksDeletedAtFromClock() {
        Expense existing = ExpenseFixture.builder().expenseId(100L).userId(1L).build();
        target(existing);
        given(expenseRepository.findActiveForUpdate(100L)).willReturn(Optional.of(existing));

        expenseManager.delete(1L, 100L, null, null);

        assertThat(existing.getDeletedAt()).isEqualTo(LocalDateTime.of(2026, 9, 12, 12, 0));
    }

    @Test
    @DisplayName("이번 달도 말일까지 조회하고 합계는 페이지와 무관하다")
    void listsWholeCurrentMonthWithCappedPageSize() {
        Expense expense = ExpenseFixture.builder()
                .expenseId(100L)
                .propertyId(1L)
                .roomId(30L)
                .amount(210_000L)
                .spentAt(LocalDate.of(2026, 9, 11))
                .category(ExpenseCategory.REPAIR_MAINTENANCE)
                .build();
        given(expenseRepository.findInRange(1L, null, null, LocalDate.of(2026, 9, 1), LocalDate.of(2026, 9, 30)))
                .willReturn(List.of(expense));
        given(propertyRepository.findAllById(List.of(1L))).willReturn(List.of(property(1L, 1L, DELETED_AT)));
        given(roomRepository.findAllById(List.of(30L))).willReturn(List.of(room(30L, 1L, 1L, "302")));
        ExpenseListResponse response = expenseManager.getExpenses(
                1L, YearMonth.of(2026, 9), null, null, ExternalExpenseType.ONCE, null, null, new PageQuery(0, 1000));
        assertThat(response.to()).isEqualTo(LocalDate.of(2026, 9, 30));
        assertThat(response.calculatedDate()).isEqualTo(TODAY);
        assertThat(response.size()).isEqualTo(100);
        assertThat(response.hasNext()).isFalse();
        assertThat(response.items()).singleElement().satisfies(item -> {
            assertThat(item.type()).isEqualTo(ExternalExpenseType.ONCE);
            assertThat(item.propertyName()).isEqualTo("공덕빌라");
            assertThat(item.roomName()).isEqualTo("302");
        });
        assertThat(response.summary().amount()).isEqualTo(210_000);
        assertThat(response.scheduledSummary().amount()).isZero();
        assertThat(expenseManager
                        .getExpenses(
                                1L,
                                YearMonth.of(2026, 9),
                                null,
                                null,
                                ExternalExpenseType.ONCE,
                                null,
                                null,
                                new PageQuery(1, 100))
                        .items())
                .isEmpty();
    }

    @Test
    @DisplayName("지출 두 번째 페이지도 제한된 크기로 계산하고 합계는 전체 기간을 유지한다")
    void slicesWithCappedSizeWithoutSkippingExpenses() {
        List<Expense> entries = IntStream.rangeClosed(1, 120)
                .mapToObj(id -> ExpenseFixture.builder()
                        .expenseId((long) id)
                        .propertyId(null)
                        .roomId(null)
                        .amount(1_000L)
                        .spentAt(LocalDate.of(2026, 9, 11))
                        .build())
                .toList();
        given(expenseRepository.findInRange(1L, null, null, LocalDate.of(2026, 9, 1), LocalDate.of(2026, 9, 30)))
                .willReturn(entries);

        ExpenseListResponse second = expenseManager.getExpenses(
                1L, YearMonth.of(2026, 9), null, null, ExternalExpenseType.ONCE, null, null, new PageQuery(1, 1000));

        assertThat(second.page()).isEqualTo(2);
        assertThat(second.size()).isEqualTo(100);
        assertThat(second.items()).hasSize(20);
        assertThat(second.items().getFirst().expenseId()).isEqualTo(20L);
        assertThat(second.items().getLast().expenseId()).isEqualTo(1L);
        assertThat(second.hasNext()).isFalse();
        assertThat(second.summary().amount()).isEqualTo(120_000L);
    }

    @Test
    @DisplayName("과거와 미래 월 모두 말일까지 조회한다")
    void allowsPastAndFutureMonths() {
        for (YearMonth month : List.of(YearMonth.of(2026, 8), YearMonth.of(2026, 10))) {
            ExpenseListResponse response = expenseManager.getExpenses(
                    1L, month, null, null, ExternalExpenseType.ONCE, null, null, new PageQuery(0, 20));
            assertThat(response.to()).isEqualTo(month.atEndOfMonth());
            assertThat(response.items()).isEmpty();
            assertThat(response.summary().categories()).hasSize(8);
        }
    }

    @Test
    @DisplayName("건물 필터는 삭제된 본인 건물을 허용하고 타인·미존재 건물은 거부한다")
    void filtersByOwnPropertyIncludingDeletedOne() {
        given(propertyRepository.findById(5L)).willReturn(Optional.of(property(5L, 9L, null)));
        given(propertyRepository.findById(6L)).willReturn(Optional.empty());
        given(propertyRepository.findById(7L)).willReturn(Optional.of(property(7L, 1L, DELETED_AT)));

        assertThatThrownBy(() -> expenseManager.getExpenses(
                        1L,
                        YearMonth.of(2026, 9),
                        5L,
                        null,
                        ExternalExpenseType.ONCE,
                        null,
                        null,
                        new PageQuery(0, 20)))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        exception -> assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.PROPERTY_FORBIDDEN));
        assertThatThrownBy(() -> expenseManager.getExpenses(
                        1L,
                        YearMonth.of(2026, 9),
                        6L,
                        null,
                        ExternalExpenseType.ONCE,
                        null,
                        null,
                        new PageQuery(0, 20)))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        exception -> assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.PROPERTY_NOT_FOUND));
        assertThat(expenseManager
                        .getExpenses(
                                1L,
                                YearMonth.of(2026, 9),
                                7L,
                                null,
                                ExternalExpenseType.ONCE,
                                null,
                                null,
                                new PageQuery(0, 20))
                        .items())
                .isEmpty();
    }

    @Test
    @DisplayName("만들 회차가 상한을 넘으면 목록을 완성하기 전에 끊는다")
    void rejectsListWhenGeneratedOccurrencesExceedLimit() {
        LocalDate from = LocalDate.of(2026, 9, 12);
        LocalDate to = LocalDate.of(2027, 9, 11);
        // 매일 반복 14개면 365일 구간에서 5,110회차라 상한 5,000을 넘는다.
        given(expenseRepository.findOverlapping(1L, null, from, to))
                .willReturn(IntStream.range(0, 14)
                        .mapToObj(index -> dailyRule(from))
                        .toList());

        assertThatThrownBy(() -> expenseManager.getExpenses(
                        1L, null, null, null, ExternalExpenseType.RECURRING, from, to, new PageQuery(0, 20)))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        exception ->
                                assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.EXPENSE_RESULT_TOO_LARGE));
    }

    @Test
    @DisplayName("일회성만으로 상한을 넘으면 정기 규칙을 읽기 전에 끊는다")
    void rejectsListBeforeReadingRulesWhenOnceRowsExceedLimit() {
        LocalDate from = LocalDate.of(2026, 9, 1);
        given(expenseRepository.findInRange(1L, null, null, from, LocalDate.of(2026, 9, 30)))
                .willReturn(IntStream.rangeClosed(1, 5_001)
                        .mapToObj(index -> ExpenseFixture.builder()
                                .expenseId((long) index)
                                .amount(1_000L)
                                .spentAt(from)
                                .build())
                        .toList());

        assertThatThrownBy(() -> expenseManager.getExpenses(
                        1L, YearMonth.of(2026, 9), null, null, null, null, null, new PageQuery(0, 20)))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        exception ->
                                assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.EXPENSE_RESULT_TOO_LARGE));
        verify(expenseRepository, never()).findOverlapping(any(), any(), any(), any());
    }

    private Expense dailyRule(LocalDate from) {
        return Expense.builder()
                .userId(1L)
                .amount(1_000L)
                .category(ExpenseCategory.OTHER)
                .recurring(true)
                .recurrenceFrequency(RecurrenceFrequency.DAILY)
                .recurrenceInterval(1)
                .recurrenceAnchorDate(from)
                .recurrenceEffectiveFrom(from)
                .build();
    }

    private void target(Expense expense) {
        given(expenseRepository.findTarget(expense.getExpenseId()))
                .willReturn(Optional.of(new ExpenseRepository.Target() {
                    public Long getUserId() {
                        return expense.getUserId();
                    }

                    public boolean isRecurring() {
                        return expense.isRecurring();
                    }

                    public Long getRecurrenceRootId() {
                        return expense.getRecurrenceRootId();
                    }
                }));
    }

    private SaveExpenseCommand request(
            Long propertyId, Long roomId, long amount, String spentAt, ExpenseCategory category, String title) {
        return new SaveExpenseCommand(
                propertyId,
                roomId,
                amount,
                LocalDate.parse(spentAt),
                com.landy.core.rental.expense.implementation.ExpenseContractMapper.toContract(category),
                title,
                null);
    }

    private Property property(long propertyId, long userId, LocalDateTime deletedAt) {
        return PropertyFixture.builder()
                .propertyId(propertyId)
                .userId(userId)
                .name("공덕빌라")
                .deletedAt(deletedAt)
                .build();
    }

    private Room room(long roomId, long propertyId, long userId, String name) {
        return RoomFixture.builder()
                .roomId(roomId)
                .propertyId(propertyId)
                .userId(userId)
                .name(name)
                .build();
    }

    private Expense withId(Expense expense, long expenseId) {
        ReflectionTestUtils.setField(expense, "expenseId", expenseId);
        return expense;
    }
}

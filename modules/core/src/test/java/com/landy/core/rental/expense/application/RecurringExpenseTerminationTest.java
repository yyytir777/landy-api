package com.landy.core.rental.expense.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.willReturn;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;

import jakarta.persistence.EntityManager;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Transactional;

import com.landy.core.global.infra.persistence.ConstraintViolationClassifier;
import com.landy.core.rental.expense.implementation.ExpenseEntryReader;
import com.landy.core.rental.expense.implementation.ExpenseManager;
import com.landy.core.rental.expense.implementation.RecurringExpenseManager;
import com.landy.core.rental.expense.infra.persistence.ExpenseRepository;
import com.landy.core.rental.property.domain.entity.Property;
import com.landy.core.rental.property.infra.persistence.PropertyRepository;
import com.landy.core.rental.room.domain.entity.Room;
import com.landy.core.rental.room.implementation.RoomManager;
import com.landy.core.rental.room.infra.persistence.RoomRepository;
import com.landy.core.rental.room.infra.persistence.RoomUpsertRepository;
import com.landy.core.support.CoreJpaTest;
import com.landy.usecases.global.application.query.PageQuery;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;
import com.landy.usecases.rental.expense.application.dto.CreateExpenseCommand;
import com.landy.usecases.rental.expense.application.dto.RecurrenceCommand;
import com.landy.usecases.rental.expense.application.dto.SaveExpenseCommand;
import com.landy.usecases.rental.expense.application.type.ExternalExpenseCategory;
import com.landy.usecases.rental.expense.application.type.ExternalExpenseScope;
import com.landy.usecases.rental.expense.application.type.ExternalExpenseType;
import com.landy.usecases.rental.expense.application.type.ExternalRecurrenceFrequency;

@CoreJpaTest
@Import({
    ExpenseService.class,
    ExpenseManager.class,
    RecurringExpenseManager.class,
    ExpenseEntryReader.class,
    RoomManager.class,
    RoomUpsertRepository.class,
    ConstraintViolationClassifier.class
})
@Transactional
class RecurringExpenseTerminationTest {

    private static final Long USER_ID = 1L;
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

    @Autowired
    private ExpenseService expenses;

    @Autowired
    private ExpenseRepository expenseRepository;

    @Autowired
    private PropertyRepository properties;

    @Autowired
    private RoomRepository rooms;

    @Autowired
    private RoomManager roomManager;

    @Autowired
    private EntityManager entityManager;

    @MockitoBean
    private Clock clock;

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void returningToTheOriginalPropertyCannotExtendEitherTheRootOrASplitRule(boolean editSplit) {
        today("2026-09-10");
        Long propertyA = properties
                .save(Property.builder().userId(USER_ID).name("A").build())
                .getPropertyId();
        Long propertyB = properties
                .save(Property.builder().userId(USER_ID).name("B").build())
                .getPropertyId();
        Long room = rooms.save(Room.forParking(USER_ID, propertyA)).getRoomId();
        Long id = expenses.create(
                USER_ID,
                new CreateExpenseCommand(ExternalExpenseType.RECURRING, request(propertyA, room, "2026-09-10", null)));
        expenses.replace(
                USER_ID,
                id,
                LocalDate.parse("2026-09-11"),
                ExternalExpenseScope.THIS_AND_FUTURE,
                request(propertyA, room, "2026-09-11", null));

        today("2026-09-12");
        roomManager.moveParkingRoom(USER_ID, room, propertyB);
        today("2026-09-20");
        roomManager.moveParkingRoom(USER_ID, room, propertyA);
        reload();
        assertThat(expenseRepository.findById(id).orElseThrow().getRecurrenceTerminatedOn())
                .isEqualTo(LocalDate.parse("2026-09-12"));

        String selected = editSplit ? "2026-09-11" : "2026-09-10";
        // 종료일까지의 과거 수정은 허용하며, 최초 규칙 교체·후속 규칙 재생성 모두 상한을 보존한다.
        expenses.replace(
                USER_ID,
                id,
                LocalDate.parse(selected),
                ExternalExpenseScope.THIS_AND_FUTURE,
                request(propertyA, room, selected, "2026-09-12"));
        reload();
        for (String end : new String[] {null, "2026-09-13"}) {
            assertThatThrownBy(() -> expenses.replace(
                            USER_ID,
                            id,
                            LocalDate.parse(selected),
                            ExternalExpenseScope.THIS_AND_FUTURE,
                            request(propertyA, room, selected, end)))
                    .isInstanceOfSatisfying(
                            BusinessException.class,
                            e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.EXPENSE_RECURRENCE_INVALID));
        }
        assertThat(expenses.getExpenses(
                                USER_ID,
                                null,
                                propertyA,
                                null,
                                null,
                                LocalDate.parse("2026-09-13"),
                                LocalDate.parse("2026-09-21"),
                                new PageQuery(0, 20))
                        .items())
                .isEmpty();

        // 복귀 후 지출은 새 정기로 등록할 수 있고, 새 정기에 이전 정기의 상한이 전파되지 않는다.
        Long newId = expenses.create(
                USER_ID,
                new CreateExpenseCommand(ExternalExpenseType.RECURRING, request(propertyA, room, "2026-09-20", null)));
        assertThat(expenses.getExpense(USER_ID, newId, LocalDate.parse("2026-09-21"))
                        .amount())
                .isEqualTo(100L);
    }

    private SaveExpenseCommand request(Long property, Long room, String date, String end) {
        return new SaveExpenseCommand(
                property,
                room,
                100L,
                LocalDate.parse(date),
                ExternalExpenseCategory.OTHER,
                null,
                new RecurrenceCommand(ExternalRecurrenceFrequency.DAILY, 1, end == null ? null : LocalDate.parse(end)));
    }

    private void today(String date) {
        willReturn(SEOUL).given(clock).getZone();
        willReturn(LocalDate.parse(date).atTime(12, 0).atZone(SEOUL).toInstant())
                .given(clock)
                .instant();
    }

    private void reload() {
        entityManager.flush();
        entityManager.clear();
    }
}

package com.landy.core.rental.expense.implementation;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.Objects;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.core.rental.expense.domain.entity.Expense;
import com.landy.core.rental.expense.domain.type.ExpenseCategory;
import com.landy.core.rental.expense.domain.type.ExpenseScope;
import com.landy.core.rental.expense.domain.type.ExpenseType;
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
import com.landy.usecases.rental.expense.application.type.ExternalExpenseScope;
import com.landy.usecases.rental.expense.application.type.ExternalExpenseType;

/** 공통 지출 API의 대상 ID와 적용 범위를 검증하고 일회성·정기 쓰기와 공통 조회를 연결한다. */
@Component
@RequiredArgsConstructor
public class ExpenseManager {

    private final ExpenseRepository expenseRepository;
    private final PropertyRepository propertyRepository;
    private final RoomRepository roomRepository;
    private final Clock clock;
    private final RecurringExpenseManager recurringExpenseManager;
    private final ExpenseEntryReader expenseEntryReader;

    /** 일회성 지출의 날짜와 연결 대상을 검증한 뒤 실제 지출 한 건을 저장한다. */
    private Long createOnce(Long userId, SaveExpenseCommand command) {
        validateDate(command.spentAt());
        validateLocation(userId, command, null);
        Expense expense = Expense.builder()
                .userId(userId)
                .propertyId(command.propertyId())
                .roomId(command.roomId())
                .amount(command.amount())
                .spentAt(command.spentAt())
                .category(ExpenseContractMapper.toDomain(command.category()))
                .title(command.title())
                .build();
        Expense savedExpense = expenseRepository.save(expense);
        return savedExpense.getExpenseId();
    }

    /** 기존 연결을 유지하는 수정은 삭제된 건물·호실에도 허용하되, 새 연결은 활성 리소스를 검증한다. */
    private ExpenseResponse replaceOnce(Long userId, Long expenseId, SaveExpenseCommand command) {
        Expense expense = requireOwnedForUpdate(userId, expenseId);
        validateDate(command.spentAt());
        Location location = validateLocation(userId, command, expense);
        expense.replace(
                command.propertyId(),
                command.roomId(),
                command.amount(),
                command.spentAt(),
                ExpenseContractMapper.toDomain(command.category()),
                command.title());
        return ExpenseResponseMapper.toExpenseResponse(
                expense,
                location.property() == null ? null : location.property().getName(),
                location.roomName());
    }

    /** 생성 유형에 맞는 반복 입력인지 확인한 뒤 일회성 저장 또는 정기 규칙 생성으로 연결한다. */
    @Transactional
    public Long create(Long userId, CreateExpenseCommand creation) {
        ExpenseType type = ExpenseContractMapper.toDomain(creation.type());
        SaveExpenseCommand command = creation.expense();
        validateRecurrenceBody(type, ExpenseScope.THIS_AND_FUTURE, command);
        return type == ExpenseType.ONCE ? createOnce(userId, command) : recurringExpenseManager.create(userId, command);
    }

    /** 공통 ID의 소유권과 변경 범위를 검증한 뒤 유형별 변경을 수행한다. 정기 지출은 예외 적용 후의 회차를 다시 읽어 반환한다. */
    @Transactional
    public ExpenseResponse replace(
            Long userId,
            Long expenseId,
            LocalDate scheduledDate,
            ExternalExpenseScope requestedScope,
            SaveExpenseCommand command) {
        ExpenseScope scope = ExpenseContractMapper.toDomain(requestedScope);
        ExpenseType type = validateTarget(userId, expenseId, scheduledDate, scope, true);
        validateRecurrenceBody(type, scope, command);
        if (type == ExpenseType.ONCE) {
            return replaceOnce(userId, expenseId, command);
        }
        recurringExpenseManager.replace(userId, expenseId, scheduledDate, scope, command);
        return expenseEntryReader.getExpense(userId, expenseId, scheduledDate);
    }

    /** 일회성 지출은 삭제 표시하고 정기 지출은 선택 회차 또는 이후 규칙을 종료하도록 연결한다. */
    @Transactional
    public void delete(Long userId, Long expenseId, LocalDate scheduledDate, ExternalExpenseScope requestedScope) {
        ExpenseScope scope = ExpenseContractMapper.toDomain(requestedScope);
        ExpenseType type = validateTarget(userId, expenseId, scheduledDate, scope, true);
        if (type == ExpenseType.ONCE) {
            Expense expense = requireOwnedForUpdate(userId, expenseId);
            expense.markDeleted(LocalDateTime.now(clock));
        } else {
            recurringExpenseManager.delete(userId, expenseId, scheduledDate, scope);
        }
    }

    /** 상세는 기간 필터 없이 공통 지출 ID와 정기 회차 날짜로 지정한다. */
    public ExpenseResponse getExpense(Long userId, Long expenseId, LocalDate scheduledDate) {
        validateTarget(userId, expenseId, scheduledDate, null, false);
        return expenseEntryReader.getExpense(userId, expenseId, scheduledDate);
    }

    /** 일회성과 정기를 합치는 공용 조회 작업에 필터와 페이지를 전달해 목록·합계 정책을 공유한다. */
    public ExpenseListResponse getExpenses(
            Long userId,
            YearMonth month,
            Long propertyId,
            ExternalExpenseCategory requestedCategory,
            ExternalExpenseType requestedType,
            LocalDate from,
            LocalDate to,
            PageQuery pageQuery) {
        ExpenseCategory category = ExpenseContractMapper.toDomain(requestedCategory);
        ExpenseType type = ExpenseContractMapper.toDomain(requestedType);
        return expenseEntryReader.getExpenses(userId, month, propertyId, category, type, from, to, pageQuery);
    }

    /** 요청의 ID를 조회한 유형으로 검증한다. 분할 규칙 행은 외부 식별자로 사용하지 않는다. */
    private ExpenseType validateTarget(Long userId, Long expenseId, LocalDate date, ExpenseScope scope, boolean write) {
        if (expenseId == null || expenseId <= 0) {
            throw BusinessException.of(ErrorCode.QUERY_PARAM_INVALID);
        }
        ExpenseRepository.Target target = expenseRepository
                .findTarget(expenseId)
                .orElseThrow(() -> BusinessException.of(ErrorCode.EXPENSE_NOT_FOUND));
        if (!Objects.equals(target.getUserId(), userId)) {
            throw BusinessException.of(ErrorCode.EXPENSE_FORBIDDEN);
        }
        if (target.isRecurring()) {
            if (target.getRecurrenceRootId() != null) {
                throw BusinessException.of(ErrorCode.EXPENSE_NOT_FOUND);
            }
            if (date == null || (write && scope == null)) {
                throw BusinessException.of(ErrorCode.QUERY_PARAM_INVALID);
            }
            return ExpenseType.RECURRING;
        }
        if (date != null) {
            throw BusinessException.of(ErrorCode.QUERY_PARAM_INVALID);
        }
        if (scope == ExpenseScope.THIS_AND_FUTURE) {
            throw BusinessException.of(ErrorCode.EXPENSE_SCOPE_INVALID);
        }
        return ExpenseType.ONCE;
    }

    /** 정기 규칙 전체를 변경할 때만 반복 설정을 요구하고, 일회성이나 단일 회차에 불필요한 반복 입력은 거부한다. */
    private void validateRecurrenceBody(ExpenseType type, ExpenseScope scope, SaveExpenseCommand command) {
        boolean required = type == ExpenseType.RECURRING && scope == ExpenseScope.THIS_AND_FUTURE;
        if (type == null || required != (command.recurrence() != null)) {
            throw BusinessException.of(ErrorCode.REQUEST_BODY_INVALID);
        }
    }

    /** 활성 지출 행을 잠그고 소유권을 확인해 변경 대상이 다른 사용자의 데이터가 되지 않게 한다. */
    private Expense requireOwnedForUpdate(Long userId, Long expenseId) {
        Expense expense = expenseRepository
                .findActiveForUpdate(expenseId)
                .orElseThrow(() -> BusinessException.of(ErrorCode.EXPENSE_NOT_FOUND));
        validateExpenseOwner(userId, expense);
        return expense;
    }

    /** 지출 변경에 앞서 소유자 불일치를 지출 접근 오류로 차단한다. */
    private void validateExpenseOwner(Long userId, Expense expense) {
        if (!Objects.equals(expense.getUserId(), userId)) {
            throw BusinessException.of(ErrorCode.EXPENSE_FORBIDDEN);
        }
    }

    /** 기존 연결 유지와 새 연결을 구분해 건물·호실 접근을 검증한다. 삭제된 연결은 유지할 수 있지만 새 연결은 활성 상태와 건물 소속이 맞아야 한다. */
    private Location validateLocation(Long userId, SaveExpenseCommand command, Expense existing) {
        if (command.propertyId() == null) {
            if (command.roomId() != null) {
                throw BusinessException.of(ErrorCode.REQUEST_BODY_INVALID);
            }
            return new Location(null, null);
        }
        boolean sameProperty = existing != null && Objects.equals(existing.getPropertyId(), command.propertyId());
        boolean sameRoom = existing != null && Objects.equals(existing.getRoomId(), command.roomId());
        boolean preserveLocation = sameProperty && (sameRoom || command.roomId() == null);
        // 기존 연결은 삭제된 건물도 허용하고 새 연결은 활성 건물만 허용한다. 지출은 건물 삭제 후에도 보존하므로
        // 건물 삭제와 경합할 것이 없고 건물 행을 잠그지 않는다.
        Property property = (preserveLocation
                        ? propertyRepository.findById(command.propertyId())
                        : propertyRepository.findByPropertyIdAndDeletedAtIsNull(command.propertyId()))
                .orElseThrow(() -> BusinessException.of(ErrorCode.PROPERTY_NOT_FOUND));
        validatePropertyOwner(userId, property);
        if (command.roomId() == null) {
            return new Location(property, null);
        }
        if (preserveLocation) {
            String roomName = roomRepository
                    .findById(command.roomId())
                    .map(Room::getDisplayName)
                    .orElse(null);
            return new Location(property, roomName);
        }
        Room room = roomRepository
                .findByRoomIdAndDeletedAtIsNull(command.roomId())
                .orElseThrow(() -> BusinessException.of(ErrorCode.ROOM_NOT_FOUND));
        if (!Objects.equals(room.getUserId(), userId)) {
            throw BusinessException.of(ErrorCode.ROOM_FORBIDDEN);
        }
        if (!Objects.equals(room.getPropertyId(), command.propertyId())) {
            throw BusinessException.of(ErrorCode.EXPENSE_ROOM_MISMATCH);
        }
        return new Location(property, room.getDisplayName());
    }

    /** 일회성 지출이 예정 지출로 등록되지 않도록 오늘 이후 날짜를 거부한다. */
    private void validateDate(LocalDate spentAt) {
        if (spentAt.isAfter(LocalDate.now(clock))) {
            throw BusinessException.of(ErrorCode.EXPENSE_SPENT_AT_IN_FUTURE);
        }
    }

    /** 지출 연결에 사용하는 건물이 요청자 소유인지 확인한다. */
    private void validatePropertyOwner(Long userId, Property property) {
        if (!Objects.equals(property.getUserId(), userId)) {
            throw BusinessException.of(ErrorCode.PROPERTY_FORBIDDEN);
        }
    }

    private record Location(Property property, String roomName) {}
}

package com.landy.core.rental.expense.implementation;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.core.rental.expense.domain.entity.Expense;
import com.landy.core.rental.expense.domain.entity.ExpenseException;
import com.landy.core.rental.expense.domain.type.ExpenseExceptionType;
import com.landy.core.rental.expense.domain.type.ExpenseScope;
import com.landy.core.rental.expense.infra.persistence.ExpenseExceptionRepository;
import com.landy.core.rental.expense.infra.persistence.ExpenseRepository;
import com.landy.core.rental.property.domain.entity.Property;
import com.landy.core.rental.property.infra.persistence.PropertyRepository;
import com.landy.core.rental.room.domain.entity.Room;
import com.landy.core.rental.room.infra.persistence.RoomRepository;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;
import com.landy.usecases.rental.expense.application.dto.RecurrenceCommand;
import com.landy.usecases.rental.expense.application.dto.SaveExpenseCommand;

/**
 * 정기 규칙의 분할·예외·부모 삭제 종료를 소유한다. 회차별 Expense 행이나 배치는 만들지 않는다.
 * 부모 잠금 뒤 최초 규칙을 잠가 생성·삭제·편집 경합을 직렬화한다.
 */
@Component
@Transactional
@RequiredArgsConstructor
public class RecurringExpenseManager {

    private final ExpenseRepository expenseRepository;
    private final ExpenseExceptionRepository expenseExceptionRepository;
    private final PropertyRepository propertyRepository;
    private final RoomRepository roomRepository;
    private final Clock clock;

    /** 오늘 이후 시작하는 정기 규칙을 만들고 건물·호실을 잠가 삭제·이동과의 경합을 막는다. 회차별 지출 행은 생성하지 않는다. */
    public Long create(Long userId, SaveExpenseCommand request) {
        validateRecurrence(request.recurrence(), request.spentAt());
        if (request.spentAt().isBefore(LocalDate.now(clock))) {
            throw BusinessException.of(ErrorCode.EXPENSE_RECURRENCE_START_IN_PAST);
        }
        if (request.propertyId() == null && request.roomId() != null) {
            throw BusinessException.of(ErrorCode.REQUEST_BODY_INVALID);
        }
        if (request.propertyId() != null) {
            Property property = lockProperty(request.propertyId());
            if (property.isDeleted()) {
                throw BusinessException.of(ErrorCode.PROPERTY_NOT_FOUND);
            }
            assertOwner(userId, property.getUserId(), ErrorCode.PROPERTY_FORBIDDEN);
        }
        if (request.roomId() != null) {
            Room room = lockRoom(request.roomId());
            if (room.isDeleted()) {
                throw BusinessException.of(ErrorCode.ROOM_NOT_FOUND);
            }
            assertOwner(userId, room.getUserId(), ErrorCode.ROOM_FORBIDDEN);
            if (!Objects.equals(room.getPropertyId(), request.propertyId())) {
                throw BusinessException.of(ErrorCode.EXPENSE_ROOM_MISMATCH);
            }
        }
        Expense initialRule = rule(null, userId, request, request.spentAt(), request.spentAt());
        Expense savedRule = expenseRepository.save(initialRule);
        return savedRule.getExpenseId();
    }

    /** 선택 회차의 OVERRIDE는 해제하고, 이후 예외는 새 규칙에도 같은 날짜의 회차가 있으면 보존한다. */
    public void replace(Long userId, Long seriesId, LocalDate date, ExpenseScope scope, SaveExpenseCommand request) {
        Expense root = lockSeries(userId, seriesId);
        List<Expense> rules = expenseRepository.findActiveSeries(seriesId);
        Expense current = requireOccurrence(seriesId, date, rules);
        if (!Objects.equals(request.propertyId(), current.getPropertyId())
                || !Objects.equals(request.roomId(), current.getRoomId())
                || !Objects.equals(request.spentAt(), date)) {
            throw BusinessException.of(ErrorCode.EXPENSE_RECURRING_LOCATION_IMMUTABLE);
        }
        if (scope == ExpenseScope.THIS_OCCURRENCE) {
            ExpenseException exception = exceptionFor(seriesId, date);
            exception.override(request.amount(), ExpenseContractMapper.toDomain(request.category()), request.title());
            expenseExceptionRepository.save(exception);
            return;
        }
        validateRecurrence(request.recurrence(), date);
        validateParentEnd(root, request.recurrence().endDate());
        LocalDate anchor = current.getRecurrenceFrequency()
                                == ExpenseContractMapper.toDomain(
                                        request.recurrence().frequency())
                        && current.getRecurrenceInterval()
                                .equals(request.recurrence().interval())
                ? current.getRecurrenceAnchorDate()
                : date;
        LocalDateTime now = LocalDateTime.now(clock);
        boolean replaceRoot = root.getRecurrenceEffectiveFrom().equals(date);
        for (Expense existing : rules) {
            if (replaceRoot && existing.getExpenseId().equals(seriesId)) {
                continue;
            }
            existing.endAt(date, now);
        }
        // PostgreSQL의 즉시 구간 배타 제약을 만족하도록 이전 구간 종료를 새 INSERT보다 먼저 반영한다.
        expenseRepository.flush();
        Expense replacement;
        if (replaceRoot) {
            replacement = root;
            replacement.replaceRule(
                    request.amount(),
                    ExpenseContractMapper.toDomain(request.category()),
                    request.title(),
                    ExpenseContractMapper.toDomain(request.recurrence().frequency()),
                    request.recurrence().interval(),
                    anchor,
                    date,
                    endExclusive(request.recurrence()));
        } else {
            Expense replacementRule = rule(seriesId, userId, request, anchor, date);
            replacement = expenseRepository.save(replacementRule);
        }
        List<ExpenseException> futureExceptions = futureExceptions(seriesId, date);
        futureExceptions.stream()
                .filter(expenseException -> (expenseException.getScheduledDate().equals(date)
                                && expenseException.getExceptionType() == ExpenseExceptionType.OVERRIDE)
                        || !replacement.occursOn(expenseException.getScheduledDate()))
                .forEach(expenseException -> expenseException.markDeleted(now));
    }

    /** 이번만 삭제는 SKIP으로 저장하고, 이후 전체 삭제는 선택 회차부터 규칙과 예외를 종료한다. */
    public void delete(Long userId, Long seriesId, LocalDate date, ExpenseScope scope) {
        lockSeries(userId, seriesId);
        List<Expense> rules = expenseRepository.findActiveSeries(seriesId);
        requireOccurrence(seriesId, date, rules);
        if (scope == ExpenseScope.THIS_OCCURRENCE) {
            ExpenseException exception = exceptionFor(seriesId, date);
            exception.skip();
            expenseExceptionRepository.save(exception);
        } else {
            endSeries(seriesId, rules, date, LocalDateTime.now(clock));
        }
    }

    /** 호출자는 건물 삭제 잠금을 보유한다. 삭제일 당일과 과거는 유지하고 다음 날부터 중단한다. */
    public void endForProperty(Long propertyId) {
        endForLocation(propertyId, null);
    }

    /** 호출자는 호실 삭제·이동 잠금을 보유한다. 이동 전 건물의 정기 지출도 이 경로에서 종료한다. */
    public void endForRoom(Long roomId) {
        endForLocation(null, roomId);
    }

    /** 삭제·이동한 건물 또는 호실의 모든 정기 묶음을 잠그고 다음 날부터 종료한다. 대상이 없는 요청은 전체 사용자 지출에 영향을 주지 않도록 거부한다. */
    private void endForLocation(Long propertyId, Long roomId) {
        // 둘 다 비면 조회 조건이 모두 참이 되어 다른 사용자의 정기 지출까지 종료한다.
        if (propertyId == null && roomId == null) {
            throw new IllegalArgumentException("정기 지출 종료 대상은 건물 또는 호실로 지정해야 합니다.");
        }
        LocalDateTime now = LocalDateTime.now(clock);
        List<Long> seriesIds = expenseRepository.findSeriesIdsByLocation(propertyId, roomId);
        for (Long seriesId : seriesIds) {
            expenseRepository.findRootForUpdate(seriesId).ifPresent(root -> {
                root.terminateRecurrence(now.toLocalDate());
                List<Expense> activeRules = expenseRepository.findActiveSeries(seriesId);
                endSeries(
                        seriesId, activeRules, root.getRecurrenceTerminatedOn().plusDays(1), now);
            });
        }
    }

    /** 선택 날짜부터 같은 묶음의 모든 규칙과 예외를 종료해 나중에 분할한 규칙이 다시 나타나지 않게 한다. */
    private void endSeries(Long seriesId, List<Expense> rules, LocalDate end, LocalDateTime now) {
        rules.forEach(rule -> rule.endAt(end, now));
        List<ExpenseException> futureExceptions = futureExceptions(seriesId, end);
        futureExceptions.forEach(expenseException -> expenseException.markDeleted(now));
    }

    /** 소유권 확인 후 건물·호실·최초 규칙 순서로 잠가 부모 삭제와 정기 편집의 잠금 순서를 맞춘다. */
    private Expense lockSeries(Long userId, Long seriesId) {
        ExpenseRepository.Location location = expenseRepository
                .findRootLocation(seriesId)
                .orElseThrow(() -> BusinessException.of(ErrorCode.EXPENSE_NOT_FOUND));
        assertOwner(userId, location.getUserId(), ErrorCode.EXPENSE_FORBIDDEN);
        if (location.getPropertyId() != null) {
            lockProperty(location.getPropertyId());
        }
        if (location.getRoomId() != null) {
            lockRoom(location.getRoomId());
        }
        return expenseRepository
                .findRootForUpdate(seriesId)
                .orElseThrow(() -> BusinessException.of(ErrorCode.EXPENSE_NOT_FOUND));
    }

    /** 선택 날짜에 실제 회차가 있고 SKIP으로 제외되지 않았는지 확인해 유효한 회차만 변경하게 한다. */
    private Expense requireOccurrence(Long seriesId, LocalDate date, List<Expense> rules) {
        Expense current = rules.stream()
                .filter(rule -> rule.occursOn(date))
                .findFirst()
                .orElseThrow(() -> BusinessException.of(ErrorCode.EXPENSE_NOT_FOUND));
        expenseExceptionRepository
                .findByRecurrenceRootIdAndScheduledDate(seriesId, date)
                .filter(expenseException -> !expenseException.isDeleted()
                        && expenseException.getExceptionType() == ExpenseExceptionType.SKIP)
                .ifPresent(expenseException -> {
                    throw BusinessException.of(ErrorCode.EXPENSE_NOT_FOUND);
                });
        return current;
    }

    /** 회차 예외를 새로 만들거나 기존 삭제 기록까지 재사용해 같은 날짜의 예외 키가 중복되지 않게 한다. */
    private ExpenseException exceptionFor(Long seriesId, LocalDate date) {
        return expenseExceptionRepository
                .findByRecurrenceRootIdAndScheduledDate(seriesId, date)
                .orElseGet(() -> ExpenseException.builder()
                        .recurrenceRootId(seriesId)
                        .scheduledDate(date)
                        .build());
    }

    /** 규칙 분할·종료 시 함께 조정해야 할 선택 날짜 이후의 활성 예외를 찾는다. */
    private List<ExpenseException> futureExceptions(Long seriesId, LocalDate date) {
        return expenseExceptionRepository.findAllByRecurrenceRootIdAndScheduledDateGreaterThanEqualAndDeletedAtIsNull(
                seriesId, date);
    }

    /** 정기 묶음의 최초 또는 분할 규칙을 만들며 기준일과 적용 시작일을 구분해 기존 반복 주기를 유지한다. */
    private Expense rule(Long seriesId, Long userId, SaveExpenseCommand request, LocalDate anchor, LocalDate from) {
        return Expense.builder()
                .recurring(true)
                .recurrenceRootId(seriesId)
                .userId(userId)
                .propertyId(request.propertyId())
                .roomId(request.roomId())
                .amount(request.amount())
                .category(ExpenseContractMapper.toDomain(request.category()))
                .title(request.title())
                .recurrenceFrequency(
                        ExpenseContractMapper.toDomain(request.recurrence().frequency()))
                .recurrenceInterval(request.recurrence().interval())
                .recurrenceAnchorDate(anchor)
                .recurrenceEffectiveFrom(from)
                .recurrenceEffectiveTo(endExclusive(request.recurrence()))
                .build();
    }

    /** 반복 간격과 종료일을 검사해 빈 규칙이나 역전된 적용 기간, 날짜 상한 넘침을 막는다. */
    private void validateRecurrence(RecurrenceCommand request, LocalDate from) {
        if (request == null || request.frequency() == null || request.interval() == null || request.interval() <= 0) {
            throw BusinessException.of(ErrorCode.REQUEST_BODY_INVALID);
        }
        if (request.endDate() != null
                && (request.endDate().isBefore(from) || request.endDate().equals(LocalDate.MAX))) {
            throw BusinessException.of(ErrorCode.EXPENSE_RECURRENCE_INVALID);
        }
    }

    /** 건물 삭제·호실 이동으로 확정한 종료일보다 정기 규칙을 다시 연장하지 못하게 한다. */
    private void validateParentEnd(Expense root, LocalDate endDate) {
        LocalDate cap = root.getRecurrenceTerminatedOn();
        if (cap != null && (endDate == null || endDate.isAfter(cap))) {
            throw BusinessException.of(ErrorCode.EXPENSE_RECURRENCE_INVALID);
        }
    }

    /** 사용자가 지정한 포함 종료일을 DB 적용 구간의 제외 종료일로 바꾸며 무기한은 그대로 유지한다. */
    private LocalDate endExclusive(RecurrenceCommand recurrence) {
        return recurrence.endDate() == null ? null : recurrence.endDate().plusDays(1);
    }

    /** 정기 규칙 생성·변경이 건물 삭제와 직렬화되도록 건물 행을 잠근다. */
    private Property lockProperty(Long propertyId) {
        return propertyRepository
                .findByIdForUpdate(propertyId)
                .orElseThrow(() -> BusinessException.of(ErrorCode.PROPERTY_NOT_FOUND));
    }

    /** 정기 규칙 생성·변경이 호실 삭제·이동과 직렬화되도록 호실 행을 잠근다. */
    private Room lockRoom(Long roomId) {
        return roomRepository
                .findByIdForUpdate(roomId)
                .orElseThrow(() -> BusinessException.of(ErrorCode.ROOM_NOT_FOUND));
    }

    /** 건물·호실·정기 지출의 소유권 불일치를 호출자가 지정한 업무 오류로 반환한다. */
    private void assertOwner(Long userId, Long ownerId, ErrorCode error) {
        if (!Objects.equals(userId, ownerId)) {
            throw BusinessException.of(error);
        }
    }
}

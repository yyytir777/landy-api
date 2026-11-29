package com.landy.core.rental.expense.implementation;

import java.time.Clock;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.core.rental.expense.application.readmodel.DailyExpenseTotal;
import com.landy.core.rental.expense.application.readmodel.ExpenseEntry;
import com.landy.core.rental.expense.domain.entity.Expense;
import com.landy.core.rental.expense.domain.entity.ExpenseException;
import com.landy.core.rental.expense.domain.type.ExpenseCategory;
import com.landy.core.rental.expense.domain.type.ExpenseExceptionType;
import com.landy.core.rental.expense.domain.type.ExpenseType;
import com.landy.core.rental.expense.infra.persistence.ExpenseExceptionRepository;
import com.landy.core.rental.expense.infra.persistence.ExpenseRepository;
import com.landy.core.rental.property.domain.entity.Property;
import com.landy.core.rental.property.infra.persistence.PropertyRepository;
import com.landy.core.rental.room.domain.entity.Room;
import com.landy.core.rental.room.infra.persistence.RoomRepository;
import com.landy.usecases.global.application.query.PageQuery;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;
import com.landy.usecases.rental.expense.application.dto.ExpenseListResponse;
import com.landy.usecases.rental.expense.application.dto.ExpenseResponse;
import com.landy.usecases.rental.expense.application.dto.ExpenseSummary;

/**
 * 일회성 지출과 계산된 정기 회차를 합친다. 목록과 수익 요약은 같은 예외 적용 규칙을 공유한다.
 * 조회는 DB에 회차를 쓰지 않는다. 격리 수준은 기본값이므로 조회 도중 다른 트랜잭션이 규칙을 분할하면
 * 원본과 예외를 서로 다른 스냅샷에서 읽을 수 있다. 한 사용자가 자기 데이터를 동시에 고치는 경우라
 * MVP 범위에서는 감수한다.
 */
@Component
@Transactional(readOnly = true)
@RequiredArgsConstructor
public class ExpenseEntryReader {

    /**
     * 목록 한 번에 만들 수 있는 회차 수. 정기 회차는 DB 행이 아니라 계산 결과라 SQL LIMIT으로 자를 수 없고,
     * 지금은 기간 전체를 만든 뒤 페이지를 잘라낸다. 상한 없이 두면 DAILY 규칙 수에 비례해 메모리와 정렬 비용이
     * 늘어난다. 상한을 넘으면 기간 축소를 요청하며 목록 계약은 docs/DOMAIN.md에서 관리한다.
     */
    private static final int MAX_ENTRIES = 5_000;

    /** 합계 계산 경로는 회차를 페이지에 싣지 않으므로 목록 상한을 적용하지 않는다. */
    private static final int NO_LIMIT = Integer.MAX_VALUE;

    private static final Comparator<ExpenseEntry> ORDER = Comparator.comparing(ExpenseEntry::spentAt)
            .reversed()
            .thenComparing(ExpenseEntry::type)
            .thenComparing(ExpenseEntry::expenseId, Comparator.reverseOrder());

    private final ExpenseRepository expenseRepository;
    private final ExpenseExceptionRepository expenseExceptionRepository;
    private final PropertyRepository propertyRepository;
    private final RoomRepository roomRepository;
    private final Clock clock;

    /** 월 전체를 조회하며 오늘 이후 회차도 페이지 대상으로 포함한다. 합계는 페이지와 무관하다. */
    public ExpenseListResponse getExpenses(
            Long userId,
            YearMonth month,
            Long propertyId,
            ExpenseCategory category,
            ExpenseType type,
            LocalDate from,
            LocalDate to,
            PageQuery pageQuery) {
        if (month != null) {
            if (from != null || to != null) {
                throw BusinessException.of(ErrorCode.QUERY_PARAM_INVALID);
            }
            from = month.atDay(1);
            to = month.atEndOfMonth();
        } else if (from == null || to == null) {
            throw BusinessException.of(ErrorCode.QUERY_PARAM_INVALID);
        }
        if (from.isAfter(to) || ChronoUnit.DAYS.between(from, to) >= 366 || to.equals(LocalDate.MAX)) {
            throw BusinessException.of(ErrorCode.EXPENSE_DATE_RANGE_INVALID);
        }
        if (propertyId != null) {
            if (propertyId <= 0) {
                throw BusinessException.of(ErrorCode.QUERY_PARAM_INVALID);
            }
            Property property = propertyRepository
                    .findById(propertyId)
                    .orElseThrow(() -> BusinessException.of(ErrorCode.PROPERTY_NOT_FOUND));
            if (!Objects.equals(property.getUserId(), userId)) {
                throw BusinessException.of(ErrorCode.PROPERTY_FORBIDDEN);
            }
        }
        List<ExpenseEntry> entries = new ArrayList<>();
        if (type != ExpenseType.RECURRING) {
            List<Expense> onceRows = expenseRepository.findInRange(userId, propertyId, category, from, to);
            // 일회성만으로 상한을 넘으면 정기 회차를 만들기 전에 거절한다.
            requireWithinLimit(onceRows.size(), MAX_ENTRIES);
            onceRows.stream().map(ExpenseEntry::once).forEach(entries::add);
        }
        if (type != ExpenseType.ONCE) {
            List<Expense> overlappingRules = expenseRepository.findOverlapping(userId, propertyId, from, to);
            List<ExpenseEntry> recurringEntries =
                    recurringEntries(overlappingRules, from, to, MAX_ENTRIES - entries.size());
            entries.addAll(recurringEntries);
        }
        entries.removeIf(entry -> category != null && entry.category() != category);
        entries.sort(ORDER);
        LocalDate today = LocalDate.now(clock);
        List<DailyExpenseTotal> totals =
                entries.stream().map(entry -> (DailyExpenseTotal) total(entry)).toList();
        int size = Math.min(pageQuery.size(), 100);
        long offset = new PageQuery(pageQuery.pageIndex(), size).offset();
        int start = (int) Math.min(offset, entries.size());
        int end = (int) Math.min(offset + size, entries.size());
        ExpenseSummary incurredSummary =
                ExpenseResponseMapper.toExpenseSummary(totals, from, to.isBefore(today) ? to : today);
        ExpenseSummary plannedSummary =
                ExpenseResponseMapper.toExpenseSummary(totals, from.isAfter(today) ? from : today.plusDays(1), to);
        List<ExpenseResponse> expenseResponses = responses(entries.subList(start, end));
        return new ExpenseListResponse(
                from,
                to,
                today,
                incurredSummary,
                plannedSummary,
                expenseResponses,
                pageQuery.pageIndex() + 1,
                size,
                end < entries.size());
    }

    /** 수익 요약은 전달받은 집계 종료일까지 계산한다. 일회성 원본은 DB의 날짜·카테고리 집계를 재사용한다. */
    public List<DailyExpenseTotal> getDailyTotals(Long userId, Long propertyId, LocalDate from, LocalDate to) {
        List<DailyExpenseTotal> storedTotals = expenseRepository.findDailyTotals(userId, propertyId, null, from, to);
        List<DailyExpenseTotal> totals = new ArrayList<>(storedTotals);
        List<Expense> overlappingRules = expenseRepository.findOverlapping(userId, propertyId, from, to);
        List<ExpenseEntry> recurringEntries = recurringEntries(overlappingRules, from, to, NO_LIMIT);
        recurringEntries.stream().map(ExpenseEntryReader::total).forEach(totals::add);
        return totals;
    }

    /** 공통 ID의 실제 유형을 따라 조회하고, 정기는 유효한 회차에 예외를 적용한다. */
    public ExpenseResponse getExpense(Long userId, Long expenseId, LocalDate scheduledDate) {
        Expense expense = expenseRepository
                .findByExpenseIdAndDeletedAtIsNull(expenseId)
                .orElseThrow(() -> BusinessException.of(ErrorCode.EXPENSE_NOT_FOUND));
        assertOwner(userId, expense.getUserId());
        if (!expense.isRecurring()) {
            ExpenseEntry entry = ExpenseEntry.once(expense);
            List<ExpenseResponse> expenseResponses = responses(List.of(entry));
            return expenseResponses.getFirst();
        }
        List<Expense> activeRules = expenseRepository.findActiveSeries(expenseId);
        List<ExpenseEntry> entries = recurringEntries(activeRules, scheduledDate, scheduledDate, NO_LIMIT);
        if (entries.isEmpty()) {
            throw BusinessException.of(ErrorCode.EXPENSE_NOT_FOUND);
        }
        List<ExpenseResponse> expenseResponses = responses(entries);
        return expenseResponses.getFirst();
    }

    /** 반복 규칙을 기간 내 회차로 계산하고 SKIP·OVERRIDE 예외를 적용한다. 회차를 DB에 생성하지 않으며 계산 중 결과 상한을 확인한다. */
    private List<ExpenseEntry> recurringEntries(List<Expense> rules, LocalDate from, LocalDate to, int limit) {
        if (rules.isEmpty()) {
            return List.of();
        }
        List<Long> ids = rules.stream().map(Expense::seriesId).distinct().toList();
        Map<OccurrenceKey, ExpenseException> exceptions = expenseExceptionRepository.findInRange(ids, from, to).stream()
                .collect(Collectors.toMap(
                        expenseException -> new OccurrenceKey(
                                expenseException.getRecurrenceRootId(), expenseException.getScheduledDate()),
                        Function.identity()));
        List<ExpenseEntry> entries = new ArrayList<>();
        for (Expense rule : rules) {
            for (LocalDate date : rule.datesBetween(from, to)) {
                ExpenseException exception = exceptions.get(new OccurrenceKey(rule.seriesId(), date));
                if (exception != null && exception.getExceptionType() == ExpenseExceptionType.SKIP) {
                    continue;
                }
                // 전부 만든 뒤 세지 않고 만드는 도중에 끊어, 규칙 수에 비례한 메모리 사용을 막는다.
                requireWithinLimit(entries.size() + 1, limit);
                entries.add(new ExpenseEntry(
                        ExpenseType.RECURRING,
                        rule.seriesId(),
                        rule.getPropertyId(),
                        rule.getRoomId(),
                        exception == null ? rule.getAmount() : exception.getOverrideAmount(),
                        date,
                        exception == null ? rule.getCategory() : exception.getOverrideCategory(),
                        exception == null ? rule.getTitle() : exception.getOverrideTitle(),
                        rule.recurrence()));
            }
        }
        return entries;
    }

    /** 목록에 필요한 건물·호실 이름과 반복 종료일을 묶어 조회한 뒤 각 지출 응답에 붙인다. 삭제된 연결도 기존 이름 조회 대상에 포함한다. */
    private List<ExpenseResponse> responses(List<ExpenseEntry> entries) {
        if (entries.isEmpty()) {
            return List.of();
        }
        Collection<Long> propertyIds = entries.stream()
                .map(ExpenseEntry::propertyId)
                .filter(Objects::nonNull)
                .distinct()
                .toList();
        Collection<Long> roomIds = entries.stream()
                .map(ExpenseEntry::roomId)
                .filter(Objects::nonNull)
                .distinct()
                .toList();
        Map<Long, Property> properties = propertyIds.isEmpty()
                ? Map.of()
                : propertyRepository.findAllById(propertyIds).stream()
                        .collect(Collectors.toMap(Property::getPropertyId, Function.identity()));
        Map<Long, Room> rooms = roomIds.isEmpty()
                ? Map.of()
                : roomRepository.findAllById(roomIds).stream()
                        .collect(Collectors.toMap(Room::getRoomId, Function.identity()));
        List<Long> seriesIds = entries.stream()
                .filter(expenseEntry -> expenseEntry.type() == ExpenseType.RECURRING)
                .map(ExpenseEntry::expenseId)
                .distinct()
                .toList();
        Map<Long, LocalDate> endDates = new HashMap<>();
        if (!seriesIds.isEmpty()) {
            expenseRepository.findSeriesEnds(seriesIds).forEach(end -> endDates.put(end.getSeriesId(), end.endDate()));
        }
        return entries.stream()
                .map(entry -> {
                    Property property = entry.propertyId() == null ? null : properties.get(entry.propertyId());
                    Room room = entry.roomId() == null ? null : rooms.get(entry.roomId());
                    return ExpenseResponseMapper.toExpenseResponse(
                            entry,
                            property == null ? null : property.getName(),
                            room == null ? null : room.getDisplayName(),
                            entry.type() == ExpenseType.RECURRING ? endDates.get(entry.expenseId()) : null);
                })
                .toList();
    }

    /** 계산 회차가 허용량을 넘으면 더 생성하기 전에 중단해 조회 한 번의 메모리 사용을 제한한다. */
    private void requireWithinLimit(int size, int limit) {
        if (size > limit) {
            throw BusinessException.of(ErrorCode.EXPENSE_RESULT_TOO_LARGE);
        }
    }

    /** 조회한 지출의 소유자가 요청자와 다른 경우 지출 접근 오류로 차단한다. */
    private void assertOwner(Long userId, Long ownerId) {
        if (!Objects.equals(userId, ownerId)) {
            throw BusinessException.of(ErrorCode.EXPENSE_FORBIDDEN);
        }
    }

    /** 계산된 지출 한 회차를 날짜·카테고리별 합계 계산에 사용할 한 건의 값으로 옮긴다. */
    private static Total total(ExpenseEntry entry) {
        return new Total(entry.spentAt(), entry.category(), entry.amount(), 1);
    }

    private record OccurrenceKey(Long seriesId, LocalDate date) {}

    private record Total(LocalDate getSpentAt, ExpenseCategory getCategory, long getAmount, long getCount)
            implements DailyExpenseTotal {}
}

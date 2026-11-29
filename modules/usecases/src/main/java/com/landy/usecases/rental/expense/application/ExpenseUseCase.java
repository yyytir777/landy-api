package com.landy.usecases.rental.expense.application;

import java.time.LocalDate;
import java.time.YearMonth;

import com.landy.usecases.global.application.query.PageQuery;
import com.landy.usecases.rental.expense.application.dto.CreateExpenseCommand;
import com.landy.usecases.rental.expense.application.dto.ExpenseListResponse;
import com.landy.usecases.rental.expense.application.dto.ExpenseResponse;
import com.landy.usecases.rental.expense.application.dto.SaveExpenseCommand;
import com.landy.usecases.rental.expense.application.type.ExternalExpenseCategory;
import com.landy.usecases.rental.expense.application.type.ExternalExpenseScope;
import com.landy.usecases.rental.expense.application.type.ExternalExpenseType;

/** 본인 지출의 목록·상세 조회와 일회성 지출·정기 회차 관리를 제공하는 공개 계약이다. */
public interface ExpenseUseCase {

    /** 일회성 지출 또는 정기 규칙 생성을 하나의 쓰기 트랜잭션으로 실행한다. */
    Long create(Long userId, CreateExpenseCommand creation);

    /** 선택 지출과 회차 범위의 변경을 한 트랜잭션에서 처리하고 예외까지 반영한 결과를 반환한다. */
    ExpenseResponse replace(
            Long userId,
            Long expenseId,
            LocalDate scheduledDate,
            ExternalExpenseScope scope,
            SaveExpenseCommand command);

    /** 지출 유형과 적용 범위에 따른 삭제를 같은 쓰기 트랜잭션으로 실행한다. 정기 회차의 제외·종료 규칙은 공용 작업에 맡긴다. */
    void delete(Long userId, Long expenseId, LocalDate scheduledDate, ExternalExpenseScope scope);

    /** 공통 지출 ID와 선택 회차 날짜를 조회 작업에 전달해 일회성·정기 상세의 접근 규칙을 공유한다. */
    ExpenseResponse getExpense(Long userId, Long expenseId, LocalDate scheduledDate);

    /** 선택 기간의 실제 지출과 예정 회차를 같은 조회 규칙으로 합쳐 목록과 합계를 제공한다. */
    ExpenseListResponse getExpenses(
            Long userId,
            YearMonth month,
            Long propertyId,
            ExternalExpenseCategory category,
            ExternalExpenseType type,
            LocalDate from,
            LocalDate to,
            PageQuery pageQuery);
}

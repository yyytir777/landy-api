package com.landy.apis.rental.expense.presentation;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.Set;

import jakarta.validation.Valid;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import io.swagger.v3.oas.annotations.Parameter;
import lombok.RequiredArgsConstructor;

import com.landy.apis.rental.expense.presentation.dto.CreateExpenseRequest;
import com.landy.apis.rental.expense.presentation.dto.SaveExpenseRequest;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;
import com.landy.usecases.rental.expense.application.ExpenseUseCase;
import com.landy.usecases.rental.expense.application.dto.CreateExpenseResponse;
import com.landy.usecases.rental.expense.application.dto.ExpenseListResponse;
import com.landy.usecases.rental.expense.application.dto.ExpenseResponse;
import com.landy.usecases.rental.expense.application.type.ExternalExpenseCategory;
import com.landy.usecases.rental.expense.application.type.ExternalExpenseScope;
import com.landy.usecases.rental.expense.application.type.ExternalExpenseType;
import com.landy.web.auth.presentation.Auth;
import com.landy.web.global.presentation.paging.Pagination;
import com.landy.web.global.presentation.paging.PaginationRequest;

@RestController
@RequestMapping("/v1/expenses")
@RequiredArgsConstructor
public class ExpenseController {

    private static final Set<String> LIST_PARAMETERS =
            Set.of("month", "from", "to", "propertyId", "category", "type", "page", "size", "sort");
    private static final Set<String> DETAIL_PARAMETERS = Set.of("expenseId", "scheduledDate");
    private static final Set<String> WRITE_PARAMETERS = Set.of("expenseId", "scheduledDate", "scope");

    private final ExpenseUseCase expenseUseCase;

    @GetMapping
    public ResponseEntity<?> getExpenses(
            @Auth Long userId,
            @RequestParam(required = false) Long expenseId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate scheduledDate,
            @RequestParam(required = false) @DateTimeFormat(pattern = "yyyy-MM") YearMonth month,
            @RequestParam(required = false) Long propertyId,
            @RequestParam(required = false) ExternalExpenseCategory category,
            @RequestParam(required = false) ExternalExpenseType type,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @Parameter(hidden = true) @Pagination(defaultSize = 20) PaginationRequest pagination,
            @RequestParam MultiValueMap<String, String> parameters) {
        // 빈 ID도 목록 요청으로 바뀌지 않게 실제 전달된 키로 상세 여부를 판단한다.
        boolean detail = parameters.containsKey("expenseId");
        validateParameters(parameters, detail ? DETAIL_PARAMETERS : LIST_PARAMETERS);
        if (detail) {
            ExpenseResponse expense = expenseUseCase.getExpense(userId, expenseId, scheduledDate);
            return ResponseEntity.ok(expense);
        }
        ExpenseListResponse expenses =
                expenseUseCase.getExpenses(userId, month, propertyId, category, type, from, to, pagination.toQuery());
        return ResponseEntity.ok(expenses);
    }

    @PostMapping
    public ResponseEntity<CreateExpenseResponse> create(
            @Auth Long userId, @Valid @RequestBody CreateExpenseRequest request) {
        ExternalExpenseType expenseType = request.type();
        Long createdExpenseId = expenseUseCase.create(userId, request.toCommand());
        CreateExpenseResponse createExpenseResponse = CreateExpenseResponse.from(expenseType, createdExpenseId);
        return ResponseEntity.status(HttpStatus.CREATED).body(createExpenseResponse);
    }

    @PutMapping
    public ResponseEntity<ExpenseResponse> replace(
            @Auth Long userId,
            @RequestParam(required = false) Long expenseId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate scheduledDate,
            @RequestParam(required = false) ExternalExpenseScope scope,
            @Valid @RequestBody SaveExpenseRequest request,
            @RequestParam MultiValueMap<String, String> parameters) {
        validateParameters(parameters, WRITE_PARAMETERS);
        ExpenseResponse expenseResponse =
                expenseUseCase.replace(userId, expenseId, scheduledDate, scope, request.toCommand());
        return ResponseEntity.ok(expenseResponse);
    }

    @DeleteMapping
    public ResponseEntity<Void> delete(
            @Auth Long userId,
            @RequestParam(required = false) Long expenseId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate scheduledDate,
            @RequestParam(required = false) ExternalExpenseScope scope,
            @RequestParam MultiValueMap<String, String> parameters) {
        validateParameters(parameters, WRITE_PARAMETERS);
        expenseUseCase.delete(userId, expenseId, scheduledDate, scope);
        return ResponseEntity.noContent().build();
    }

    /** 상세를 목록 필터로 오해하거나 중복·빈 식별자를 무시한 채 다른 지출을 처리하지 않도록 검증한다. */
    private void validateParameters(MultiValueMap<String, String> parameters, Set<String> allowed) {
        parameters.forEach((name, values) -> {
            if (!allowed.contains(name)
                    || (!name.equals("sort") && values.size() != 1)
                    || values.stream().anyMatch(String::isBlank)) {
                throw BusinessException.of(ErrorCode.QUERY_PARAM_INVALID);
            }
        });
    }
}

package com.landy.apis.rental.presentation;

import java.time.YearMonth;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.RequiredArgsConstructor;

import com.landy.usecases.rental.application.RentalQueryUseCase;
import com.landy.usecases.rental.application.dto.RentalCalendarResponse;
import com.landy.usecases.rental.application.dto.RentalSummaryResponse;
import com.landy.web.auth.presentation.Auth;

@RestController
@RequestMapping("/v1/rental")
@RequiredArgsConstructor
public class RentalController {

    private final RentalQueryUseCase rentalQueryUseCase;

    @GetMapping("/summary")
    public ResponseEntity<RentalSummaryResponse> getSummary(
            @Auth Long userId,
            @RequestParam @DateTimeFormat(pattern = "yyyy-MM") YearMonth month,
            @RequestParam(required = false) Long propertyId,
            @Parameter(
                            description = "선택 월을 포함한 추이 개월 수",
                            schema =
                                    @Schema(
                                            type = "integer",
                                            allowableValues = {"6", "12", "24"},
                                            defaultValue = "6"))
                    @RequestParam(defaultValue = "6")
                    int trendMonths) {
        RentalSummaryResponse rentalSummaryResponse =
                rentalQueryUseCase.getSummary(userId, month, propertyId, trendMonths);
        return ResponseEntity.ok(rentalSummaryResponse);
    }

    @GetMapping("/calendar")
    public ResponseEntity<RentalCalendarResponse> getCalendar(
            @Auth Long userId,
            @Parameter(
                            description = "실제 일정월. 과거·현재·미래 월 허용",
                            required = true,
                            schema = @Schema(type = "string", format = "year-month", example = "2026-10"))
                    @RequestParam
                    @DateTimeFormat(pattern = "yyyy-MM")
                    YearMonth month,
            @Parameter(description = "선택 건물 ID. 생략하면 로그인 사용자의 전체 미삭제 계약") @RequestParam(required = false)
                    Long propertyId) {
        RentalCalendarResponse response = rentalQueryUseCase.getCalendar(userId, month, propertyId);
        return ResponseEntity.ok(response);
    }
}

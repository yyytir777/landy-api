package com.landy.apis.sms.presentation;

import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import io.swagger.v3.oas.annotations.Parameter;
import lombok.RequiredArgsConstructor;

import com.landy.apis.sms.presentation.dto.CreateSmsHistoryRequest;
import com.landy.usecases.sms.application.SmsHistoryUseCase;
import com.landy.usecases.sms.application.dto.SmsHistoryListResponse;
import com.landy.usecases.sms.application.dto.SmsHistoryResponse;
import com.landy.web.auth.presentation.Auth;
import com.landy.web.global.presentation.paging.Pagination;
import com.landy.web.global.presentation.paging.PaginationRequest;

@RestController
@RequiredArgsConstructor
@RequestMapping("/v1/sms-histories")
public class SmsHistoryController {

    private final SmsHistoryUseCase smsHistoryUseCase;

    @PostMapping
    public ResponseEntity<SmsHistoryResponse> createHistory(
            @Auth Long userId, @Valid @RequestBody CreateSmsHistoryRequest request) {
        SmsHistoryResponse smsHistoryResponse = smsHistoryUseCase.createHistory(userId, request.toCommand());
        return ResponseEntity.status(HttpStatus.CREATED).body(smsHistoryResponse);
    }

    @GetMapping
    public ResponseEntity<SmsHistoryListResponse> getHistories(
            @Auth Long userId, @Parameter(hidden = true) @Pagination PaginationRequest pagination) {
        SmsHistoryListResponse smsHistoryListResponse = smsHistoryUseCase.getHistories(userId, pagination.toQuery());
        return ResponseEntity.status(HttpStatus.OK).body(smsHistoryListResponse);
    }

    @GetMapping("/{smsHistoryId}")
    public ResponseEntity<SmsHistoryResponse> getHistory(@Auth Long userId, @PathVariable Long smsHistoryId) {
        SmsHistoryResponse smsHistoryResponse = smsHistoryUseCase.getHistory(userId, smsHistoryId);
        return ResponseEntity.status(HttpStatus.OK).body(smsHistoryResponse);
    }
}

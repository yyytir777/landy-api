package com.landy.admin.presentation;

import java.time.LocalDate;

import org.springdoc.core.annotations.ParameterObject;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import lombok.RequiredArgsConstructor;

import com.landy.admin.application.AdminPaymentService;
import com.landy.admin.application.dto.AdminPaymentDuplicateResponse;
import com.landy.admin.application.dto.AdminPaymentListResponse;
import com.landy.admin.application.dto.AdminPaymentSummary;
import com.landy.admin.domain.type.AdminPaymentSource;

@RestController
@RequiredArgsConstructor
@RequestMapping("/v1/admin/payments")
public class AdminPaymentController {

    private final AdminPaymentService adminPaymentService;

    @GetMapping
    public ResponseEntity<AdminPaymentListResponse> getPayments(
            @RequestParam(required = false) Long userId,
            @RequestParam(required = false) Long tenantId,
            @RequestParam(required = false) Long paymentId,
            @RequestParam(required = false) Long propertyId,
            @RequestParam(required = false) AdminPaymentSource source,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate paidFrom,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate paidTo,
            @ParameterObject @PageableDefault(size = 20) Pageable pageable) {
        AdminPaymentListResponse paymentListResponse = adminPaymentService.getPayments(
                userId, tenantId, paymentId, propertyId, source, from, to, paidFrom, paidTo, pageable);
        return ResponseEntity.ok(paymentListResponse);
    }

    @GetMapping("/duplicates")
    public ResponseEntity<AdminPaymentDuplicateResponse> getDuplicates(
            @RequestParam(required = false) Long tenantId,
            @ParameterObject @PageableDefault(size = 20) Pageable pageable) {
        AdminPaymentDuplicateResponse paymentDuplicateResponse = adminPaymentService.getDuplicates(tenantId, pageable);
        return ResponseEntity.ok(paymentDuplicateResponse);
    }

    @GetMapping("/{id}")
    public ResponseEntity<AdminPaymentSummary> getPaymentDetail(@PathVariable Long id) {
        AdminPaymentSummary paymentSummary = adminPaymentService.getPaymentDetail(id);
        return ResponseEntity.ok(paymentSummary);
    }
}

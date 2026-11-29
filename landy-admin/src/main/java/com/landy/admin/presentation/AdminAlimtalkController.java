package com.landy.admin.presentation;

import java.time.LocalDate;

import jakarta.validation.Valid;

import org.springdoc.core.annotations.ParameterObject;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PageableDefault;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import lombok.RequiredArgsConstructor;

import com.landy.admin.application.AdminAlimtalkService;
import com.landy.admin.application.dto.AdminAlimtalkListResponse;
import com.landy.admin.application.dto.AdminAlimtalkRemoteTemplateResponse;
import com.landy.admin.application.dto.AdminAlimtalkSearchCriteria;
import com.landy.admin.application.dto.AdminAlimtalkSummary;
import com.landy.admin.application.dto.AdminAlimtalkTemplateListResponse;
import com.landy.admin.application.dto.AdminAlimtalkTemplateSummary;
import com.landy.admin.application.dto.AdminSendTestAlimtalkResponse;
import com.landy.admin.domain.type.AdminAlimtalkStatus;
import com.landy.admin.domain.type.AdminAlimtalkTrigger;
import com.landy.admin.domain.type.AdminAlimtalkType;
import com.landy.admin.implementation.AdminOperationalDisplayReader;
import com.landy.admin.presentation.dto.AdminResolveAlimtalkRequest;
import com.landy.admin.presentation.dto.AdminSendTestAlimtalkRequest;
import com.landy.admin.presentation.dto.AdminUpdateAlimtalkTemplateRequest;

@RestController
@RequiredArgsConstructor
@RequestMapping("/v1/admin/alimtalks")
public class AdminAlimtalkController {

    private final AdminAlimtalkService adminAlimtalkService;
    private final AdminOperationalDisplayReader displayReader;

    @GetMapping
    public ResponseEntity<AdminAlimtalkListResponse> getAlimtalks(
            @RequestParam(required = false) Long userId,
            @RequestParam(required = false) Long tenantId,
            @RequestParam(required = false) AdminAlimtalkType type,
            @RequestParam(required = false) AdminAlimtalkTrigger triggerSource,
            @RequestParam(required = false) AdminAlimtalkStatus status,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) Long alimtalkId,
            @RequestParam(required = false) String messageId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate requestedFrom,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate requestedTo,
            @ParameterObject @PageableDefault(size = 20, sort = "createdAt", direction = Sort.Direction.DESC)
                    Pageable pageable) {
        AdminAlimtalkListResponse alimtalkListResponse = adminAlimtalkService.getAlimtalks(
                userId,
                tenantId,
                type,
                triggerSource,
                status,
                from,
                to,
                new AdminAlimtalkSearchCriteria(alimtalkId, messageId, requestedFrom, requestedTo),
                pageable);
        return ResponseEntity.ok(displayReader.alimtalks(alimtalkListResponse));
    }

    @GetMapping("/templates")
    public ResponseEntity<AdminAlimtalkTemplateListResponse> getTemplates() {
        AdminAlimtalkTemplateListResponse alimtalkTemplateListResponse = adminAlimtalkService.getTemplates();
        return ResponseEntity.ok(alimtalkTemplateListResponse);
    }

    @GetMapping("/templates/{type}/remote")
    public ResponseEntity<AdminAlimtalkRemoteTemplateResponse> getRemoteTemplate(@PathVariable AdminAlimtalkType type) {
        AdminAlimtalkRemoteTemplateResponse alimtalkRemoteTemplateResponse =
                adminAlimtalkService.getRemoteTemplate(type);
        return ResponseEntity.ok(alimtalkRemoteTemplateResponse);
    }

    @PostMapping("/templates/{type}/sync")
    public ResponseEntity<AdminAlimtalkTemplateSummary> syncTemplate(@PathVariable AdminAlimtalkType type) {
        AdminAlimtalkTemplateSummary summary = adminAlimtalkService.syncTemplate(type);
        return ResponseEntity.ok(summary);
    }

    @PostMapping("/test-sends")
    public ResponseEntity<AdminSendTestAlimtalkResponse> sendTest(
            @Valid @RequestBody AdminSendTestAlimtalkRequest request) {
        AdminSendTestAlimtalkResponse sendTestAlimtalkResponse = adminAlimtalkService.sendTest(request.toCommand());
        return ResponseEntity.ok(sendTestAlimtalkResponse);
    }

    /** 제출 전 좌초한 요청이나 결과 대기 중인 요청을 종결한다. 새 발송은 하지 않는다. */
    @PatchMapping("/{alimtalkId}/resolution")
    public ResponseEntity<AdminAlimtalkSummary> resolveUnfinished(
            @PathVariable Long alimtalkId, @Valid @RequestBody AdminResolveAlimtalkRequest request) {
        AdminAlimtalkSummary alimtalkSummary = adminAlimtalkService.resolveUnfinished(alimtalkId, request.toCommand());
        return ResponseEntity.ok(alimtalkSummary);
    }

    @PatchMapping("/templates/{type}")
    public ResponseEntity<AdminAlimtalkTemplateSummary> updateTemplate(
            @PathVariable AdminAlimtalkType type, @Valid @RequestBody AdminUpdateAlimtalkTemplateRequest request) {
        AdminAlimtalkTemplateSummary alimtalkTemplateSummary =
                adminAlimtalkService.updateTemplate(type, request.toCommand());
        return ResponseEntity.ok(alimtalkTemplateSummary);
    }
}

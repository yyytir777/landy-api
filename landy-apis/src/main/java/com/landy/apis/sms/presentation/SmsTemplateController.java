package com.landy.apis.sms.presentation;

import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import lombok.RequiredArgsConstructor;

import com.landy.apis.sms.presentation.dto.CreateSmsTemplateRequest;
import com.landy.apis.sms.presentation.dto.UpdateSmsTemplateRequest;
import com.landy.usecases.sms.application.SmsTemplateUseCase;
import com.landy.usecases.sms.application.dto.SmsTemplateListResponse;
import com.landy.usecases.sms.application.dto.SmsTemplateResponse;
import com.landy.web.auth.presentation.Auth;

@RestController
@RequiredArgsConstructor
@RequestMapping("/v1/sms-templates")
public class SmsTemplateController {

    private final SmsTemplateUseCase smsTemplateUseCase;

    @GetMapping
    public ResponseEntity<SmsTemplateListResponse> getTemplates(@Auth Long userId) {
        SmsTemplateListResponse smsTemplateListResponse = smsTemplateUseCase.getTemplates(userId);
        return ResponseEntity.status(HttpStatus.OK).body(smsTemplateListResponse);
    }

    @PostMapping
    public ResponseEntity<SmsTemplateResponse> createTemplate(
            @Auth Long userId, @Valid @RequestBody CreateSmsTemplateRequest request) {
        SmsTemplateResponse smsTemplateResponse = smsTemplateUseCase.createTemplate(userId, request.toCommand());
        return ResponseEntity.status(HttpStatus.CREATED).body(smsTemplateResponse);
    }

    @PatchMapping("/{smsTemplateId}")
    public ResponseEntity<SmsTemplateResponse> updateTemplate(
            @Auth Long userId, @PathVariable Long smsTemplateId, @Valid @RequestBody UpdateSmsTemplateRequest request) {
        SmsTemplateResponse smsTemplateResponse =
                smsTemplateUseCase.updateTemplate(userId, smsTemplateId, request.toCommand());
        return ResponseEntity.status(HttpStatus.OK).body(smsTemplateResponse);
    }

    @DeleteMapping("/{smsTemplateId}")
    public ResponseEntity<Void> deleteTemplate(@Auth Long userId, @PathVariable Long smsTemplateId) {
        smsTemplateUseCase.deleteTemplate(userId, smsTemplateId);
        return ResponseEntity.status(HttpStatus.NO_CONTENT).build();
    }
}

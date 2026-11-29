package com.landy.apis.bootstrap.presentation;

import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import lombok.RequiredArgsConstructor;

import com.landy.apis.bootstrap.presentation.dto.AppBootstrapRequest;
import com.landy.usecases.bootstrap.application.AppBootstrapUseCase;
import com.landy.usecases.bootstrap.application.dto.AppBootstrapResponse;

@RestController
@RequiredArgsConstructor
@RequestMapping("/app")
public class AppBootstrapController {

    private final AppBootstrapUseCase appBootstrapUseCase;

    @PostMapping("/bootstrap")
    public ResponseEntity<AppBootstrapResponse> bootstrap(@Valid @RequestBody AppBootstrapRequest request) {
        AppBootstrapResponse response = appBootstrapUseCase.bootstrap(request.toCommand());
        return ResponseEntity.status(HttpStatus.OK).body(response);
    }
}

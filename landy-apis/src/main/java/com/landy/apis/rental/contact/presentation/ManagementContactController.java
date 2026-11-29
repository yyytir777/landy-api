package com.landy.apis.rental.contact.presentation;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Positive;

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

import com.landy.apis.rental.contact.presentation.dto.CreateManagementContactRequest;
import com.landy.apis.rental.contact.presentation.dto.UpdateManagementContactRequest;
import com.landy.usecases.rental.contact.application.ManagementContactUseCase;
import com.landy.usecases.rental.contact.application.dto.CreateManagementContactCommand;
import com.landy.usecases.rental.contact.application.dto.CreateManagementContactResponse;
import com.landy.usecases.rental.contact.application.dto.ManagementContactResponse;
import com.landy.usecases.rental.contact.application.dto.UpdateManagementContactCommand;
import com.landy.web.auth.presentation.Auth;

@RestController
@RequiredArgsConstructor
@RequestMapping("/v1/management-contacts")
public class ManagementContactController {

    private final ManagementContactUseCase managementContactUseCase;

    @GetMapping("/{managementContactId}")
    public ManagementContactResponse getManagementContact(
            @Auth Long userId, @PathVariable @Positive Long managementContactId) {
        return managementContactUseCase.getManagementContact(userId, managementContactId);
    }

    @PostMapping
    public ResponseEntity<CreateManagementContactResponse> createManagementContact(
            @Auth Long userId, @Valid @RequestBody CreateManagementContactRequest request) {
        CreateManagementContactCommand command = request.toCommand();
        Long managementContactId = managementContactUseCase.createManagementContact(userId, command);
        CreateManagementContactResponse response = CreateManagementContactResponse.of(managementContactId);
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    @PatchMapping("/{managementContactId}")
    public ManagementContactResponse updateManagementContact(
            @Auth Long userId,
            @PathVariable @Positive Long managementContactId,
            @Valid @RequestBody UpdateManagementContactRequest request) {
        UpdateManagementContactCommand command = request.toCommand();
        return managementContactUseCase.updateManagementContact(userId, managementContactId, command);
    }

    @DeleteMapping("/{managementContactId}")
    public ResponseEntity<Void> deleteManagementContact(
            @Auth Long userId, @PathVariable @Positive Long managementContactId) {
        managementContactUseCase.deleteManagementContact(userId, managementContactId);
        return ResponseEntity.noContent().build();
    }
}

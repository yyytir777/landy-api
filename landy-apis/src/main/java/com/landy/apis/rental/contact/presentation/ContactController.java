package com.landy.apis.rental.contact.presentation;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import lombok.RequiredArgsConstructor;

import com.landy.usecases.rental.contact.application.ContactQueryUseCase;
import com.landy.usecases.rental.contact.application.dto.ContactDirectoryResponse;
import com.landy.web.auth.presentation.Auth;

@RestController
@RequiredArgsConstructor
@RequestMapping("/v1/contacts")
public class ContactController {

    private final ContactQueryUseCase contactQueryUseCase;

    @GetMapping
    public ContactDirectoryResponse getContacts(@Auth Long userId) {
        return contactQueryUseCase.getContacts(userId);
    }
}

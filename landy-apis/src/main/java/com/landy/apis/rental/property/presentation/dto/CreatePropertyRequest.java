package com.landy.apis.rental.property.presentation.dto;

import jakarta.validation.constraints.NotBlank;

import org.hibernate.validator.constraints.CodePointLength;

import io.swagger.v3.oas.annotations.media.Schema;

import com.landy.usecases.rental.property.application.dto.CreatePropertyCommand;

public record CreatePropertyRequest(
        @NotBlank @CodePointLength(max = 255) @Schema(maxLength = 255)
        String name,

        @CodePointLength(max = 255) @Schema(maxLength = 255) String address) {

    public CreatePropertyCommand toCommand() {
        return new CreatePropertyCommand(name, address);
    }
}

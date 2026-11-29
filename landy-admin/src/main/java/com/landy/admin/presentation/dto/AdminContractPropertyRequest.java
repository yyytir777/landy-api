package com.landy.admin.presentation.dto;

import jakarta.validation.constraints.NotBlank;

import org.hibernate.validator.constraints.CodePointLength;

import io.swagger.v3.oas.annotations.media.Schema;

import com.landy.admin.application.dto.AdminContractPropertyValues;

public record AdminContractPropertyRequest(
        @NotBlank @CodePointLength(max = 255) @Schema(maxLength = 255)
        String name,

        @CodePointLength(max = 255) @Schema(maxLength = 255) String address) {

    public AdminContractPropertyValues toValues() {
        return new AdminContractPropertyValues(name, address);
    }
}

package com.landy.admin.presentation.dto;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;

import org.hibernate.validator.constraints.CodePointLength;

import com.fasterxml.jackson.annotation.JsonIgnore;

import io.swagger.v3.oas.annotations.media.Schema;

import com.landy.admin.application.dto.AdminUpdatePropertyCommand;

public record AdminUpdatePropertyRequest(
        @NotBlank @CodePointLength(max = 255) @Schema(maxLength = 255)
        String name,

        @CodePointLength(max = 255) @Schema(maxLength = 255) String address,

        @Schema(description = "true이면 기존 주소를 삭제한다. 주소값과 함께 보낼 수 없다.")
        Boolean clearAddress) {

    @JsonIgnore
    @AssertTrue(message = "주소 삭제와 주소값은 함께 보낼 수 없습니다.") public boolean isAddressInputValid() {
        return !Boolean.TRUE.equals(clearAddress) || address == null;
    }

    public AdminUpdatePropertyCommand toCommand() {
        return new AdminUpdatePropertyCommand(name, address, Boolean.TRUE.equals(clearAddress));
    }
}

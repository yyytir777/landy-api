package com.landy.apis.rental.property.presentation.dto;

import jakarta.validation.constraints.NotBlank;

import org.hibernate.validator.constraints.CodePointLength;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonSetter;

import com.landy.usecases.rental.property.application.dto.UpdatePropertyCommand;

/** Jackson setter 호출 여부로 주소 생략과 명시적인 null 삭제를 구분한다. */
public class UpdatePropertyRequest {
    @JsonProperty
    @NotBlank @CodePointLength(max = 255)
    private String name;

    @CodePointLength(max = 255)
    private String address;

    private boolean addressProvided;

    @JsonSetter("address")
    public void setAddress(String address) {
        this.address = address;
        this.addressProvided = true;
    }

    public UpdatePropertyCommand toCommand() {
        return new UpdatePropertyCommand(name, address, addressProvided);
    }
}

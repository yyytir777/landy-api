package com.landy.usecases.rental.property.application.dto;

/** 주소 생략은 유지, 명시 null은 삭제다. */
public record UpdatePropertyCommand(String name, String address, boolean addressProvided) {
    public UpdatePropertyCommand(String name, String address) {
        this(name, address, address != null);
    }
}

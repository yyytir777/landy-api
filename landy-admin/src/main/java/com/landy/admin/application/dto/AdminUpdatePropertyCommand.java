package com.landy.admin.application.dto;

public record AdminUpdatePropertyCommand(String name, String address, boolean clearAddress) {

    public AdminUpdatePropertyCommand(String name, String address) {
        this(name, address, false);
    }
}

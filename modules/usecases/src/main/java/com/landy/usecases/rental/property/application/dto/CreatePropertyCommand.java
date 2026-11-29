package com.landy.usecases.rental.property.application.dto;

/** 건물을 생성할 입력이다. */
public record CreatePropertyCommand(String name, String address) {}

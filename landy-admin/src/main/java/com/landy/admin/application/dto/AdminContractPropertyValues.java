package com.landy.admin.application.dto;

/** 계약 등록과 함께 저장할 건물 이름과 주소다. null 주소는 주소 비우기다. */
public record AdminContractPropertyValues(String name, String address) {}

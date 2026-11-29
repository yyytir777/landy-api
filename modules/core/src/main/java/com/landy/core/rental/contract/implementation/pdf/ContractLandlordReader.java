package com.landy.core.rental.contract.implementation.pdf;

/** 계약서에 필요한 활성 계정 연락처만 제공하는 경계다. */
public interface ContractLandlordReader {
    String readPhone(Long userId);
}

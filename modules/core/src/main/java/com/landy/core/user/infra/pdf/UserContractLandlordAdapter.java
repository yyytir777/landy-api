package com.landy.core.user.infra.pdf;

import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

import com.landy.core.rental.contract.implementation.pdf.ContractLandlordReader;
import com.landy.core.user.implementation.UserReader;

/** 사용자 엔티티를 임대 업무에 노출하지 않고 활성 계정 전화만 반환한다. */
@Component
@RequiredArgsConstructor
public class UserContractLandlordAdapter implements ContractLandlordReader {
    private final UserReader userReader;

    @Override
    public String readPhone(Long userId) {
        return userReader.getActive(userId).getPhone();
    }
}

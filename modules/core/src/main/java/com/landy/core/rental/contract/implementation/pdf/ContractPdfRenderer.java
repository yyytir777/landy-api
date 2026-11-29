package com.landy.core.rental.contract.implementation.pdf;

public interface ContractPdfRenderer {

    /** 템플릿에 표시 값과 선택 표시를 기입한다. 입력 오류는 필드명만 담아 반환한다. */
    byte[] render(String templateVersion, ContractPdfValues values);
}

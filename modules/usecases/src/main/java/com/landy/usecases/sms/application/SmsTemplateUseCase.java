package com.landy.usecases.sms.application;

import com.landy.usecases.sms.application.dto.CreateSmsTemplateCommand;
import com.landy.usecases.sms.application.dto.SmsTemplateListResponse;
import com.landy.usecases.sms.application.dto.SmsTemplateResponse;
import com.landy.usecases.sms.application.dto.UpdateSmsTemplateCommand;

/** 사용자 문자 템플릿의 조회·생성·수정·삭제를 제공하는 공개 계약이다. */
public interface SmsTemplateUseCase {

    /**
     * 최초 기본 템플릿 준비가 끝난 뒤 활성 목록을 읽어 시드와 조회를 같은 트랜잭션으로 묶는다.
     */
    SmsTemplateListResponse getTemplates(Long userId);

    /**
     * 사용자가 작성한 문자 템플릿을 저장하고 생성 결과를 반환한다.
     */
    SmsTemplateResponse createTemplate(Long userId, CreateSmsTemplateCommand command);

    /**
     * 템플릿 소유권 검사와 내용 변경을 같은 쓰기 트랜잭션에서 수행한다.
     */
    SmsTemplateResponse updateTemplate(Long userId, Long smsTemplateId, UpdateSmsTemplateCommand command);

    /**
     * 사용자 소유 템플릿을 비활성화해 이후 목록과 사용 대상에서 제외한다.
     */
    void deleteTemplate(Long userId, Long smsTemplateId);
}

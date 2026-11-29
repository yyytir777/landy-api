package com.landy.core.rental.contact.application;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.core.rental.contact.domain.entity.ManagementContact;
import com.landy.core.rental.contact.implementation.ManagementContactReader;
import com.landy.core.rental.contact.implementation.ManagementContactWriter;
import com.landy.usecases.rental.contact.application.ManagementContactUseCase;
import com.landy.usecases.rental.contact.application.dto.CreateManagementContactCommand;
import com.landy.usecases.rental.contact.application.dto.ManagementContactResponse;
import com.landy.usecases.rental.contact.application.dto.UpdateManagementContactCommand;

/** 관리 연락처와 연결의 검증·변경을 하나의 쓰기 트랜잭션으로 묶는다. */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class ManagementContactService implements ManagementContactUseCase {

    private final ManagementContactReader managementContactReader;
    private final ManagementContactWriter managementContactWriter;

    /** 소유한 활성 연락처 상세를 읽는다. */
    @Override
    public ManagementContactResponse getManagementContact(Long userId, Long managementContactId) {
        return managementContactReader.getManagementContact(userId, managementContactId);
    }

    /** 활성 사용자와 연결 건물의 소유권을 확인한 뒤 연락처와 연결을 함께 저장한다. */
    @Override
    @Transactional
    public Long createManagementContact(Long userId, CreateManagementContactCommand command) {
        return managementContactWriter.create(userId, command);
    }

    /** 본문과 연결을 함께 수정하고 같은 트랜잭션의 최신 상세를 반환한다. */
    @Override
    @Transactional
    public ManagementContactResponse updateManagementContact(
            Long userId, Long managementContactId, UpdateManagementContactCommand command) {
        ManagementContact contact = managementContactWriter.update(userId, managementContactId, command);
        return managementContactReader.toResponse(contact);
    }

    /** 연락처와 모든 활성 연결을 같은 트랜잭션에서 삭제 표시한다. */
    @Override
    @Transactional
    public void deleteManagementContact(Long userId, Long managementContactId) {
        managementContactWriter.delete(userId, managementContactId);
    }
}

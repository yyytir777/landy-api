package com.landy.core.rental.contact.application;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.core.rental.contact.application.readmodel.ContactDirectorySource;
import com.landy.core.rental.contact.implementation.ContactDirectoryAssembler;
import com.landy.core.rental.contact.implementation.ContactDirectoryLoader;
import com.landy.usecases.rental.contact.application.ContactQueryUseCase;
import com.landy.usecases.rental.contact.application.dto.ContactDirectoryResponse;

/** 기본 격리의 읽기 트랜잭션에서 하나의 한국 기준 시각으로 통합 연락처를 조회한다. */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class ContactQueryService implements ContactQueryUseCase {

    private final ContactDirectoryLoader contactDirectoryLoader;
    private final ContactDirectoryAssembler contactDirectoryAssembler;

    /** 모든 원천의 조회와 수납 계산이 성공했을 때만 완전한 디렉터리를 반환한다. */
    @Override
    public ContactDirectoryResponse getContacts(Long userId) {
        ContactDirectorySource source = contactDirectoryLoader.load(userId);
        return contactDirectoryAssembler.assemble(source);
    }
}

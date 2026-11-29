package com.landy.usecases.rental.contact.application;

import com.landy.usecases.rental.contact.application.dto.ContactDirectoryResponse;

/** 연락 화면의 건물과 세입자·관리 연락처를 한 번에 제공한다. */
public interface ContactQueryUseCase {

    ContactDirectoryResponse getContacts(Long userId);
}

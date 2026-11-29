package com.landy.usecases.rental.contact.application;

import com.landy.usecases.rental.contact.application.dto.CreateManagementContactCommand;
import com.landy.usecases.rental.contact.application.dto.ManagementContactResponse;
import com.landy.usecases.rental.contact.application.dto.UpdateManagementContactCommand;

/** 임대인이 소유한 관리 연락처의 상세와 쓰기 작업을 제공한다. */
public interface ManagementContactUseCase {

    ManagementContactResponse getManagementContact(Long userId, Long managementContactId);

    Long createManagementContact(Long userId, CreateManagementContactCommand command);

    ManagementContactResponse updateManagementContact(
            Long userId, Long managementContactId, UpdateManagementContactCommand command);

    void deleteManagementContact(Long userId, Long managementContactId);
}

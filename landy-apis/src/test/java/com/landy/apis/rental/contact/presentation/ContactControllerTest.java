package com.landy.apis.rental.contact.presentation;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.landy.usecases.auth.application.AuthUseCase;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;
import com.landy.usecases.rental.contact.application.ContactQueryUseCase;
import com.landy.usecases.rental.contact.application.ManagementContactUseCase;
import com.landy.usecases.rental.contact.application.dto.ContactDirectoryResponse;
import com.landy.usecases.rental.contact.application.dto.ContactPropertyResponse;
import com.landy.usecases.rental.contact.application.dto.CreateManagementContactCommand;
import com.landy.usecases.rental.contact.application.dto.ManagementContactItem;
import com.landy.usecases.rental.contact.application.dto.ManagementContactResponse;
import com.landy.usecases.rental.contact.application.dto.TenantContactItem;
import com.landy.usecases.rental.contact.application.dto.UpdateManagementContactCommand;
import com.landy.usecases.rental.tenant.application.type.ExternalContractType;
import com.landy.usecases.rental.tenant.application.type.ExternalTenantCollectionStatus;
import com.landy.web.auth.presentation.AuthArgumentResolver;
import com.landy.web.auth.presentation.AuthInterceptor;
import com.landy.web.global.exception.GlobalExceptionHandler;

/** 공개 UseCase만 mock하여 인증된 소유자 전달과 혼합 응답/쓰기 HTTP 계약을 확인한다. */
@ExtendWith(MockitoExtension.class)
class ContactControllerTest {
    @Mock
    private AuthUseCase auth;

    @Mock
    private ContactQueryUseCase directory;

    @Mock
    private ManagementContactUseCase contacts;

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        lenient().when(auth.authenticate("access", false)).thenReturn(7L);
        mvc = MockMvcBuilders.standaloneSetup(
                        new ContactController(directory), new ManagementContactController(contacts))
                .setCustomArgumentResolvers(new AuthArgumentResolver())
                .setControllerAdvice(new GlobalExceptionHandler(false))
                .addInterceptors(new AuthInterceptor(auth))
                .build();
    }

    @Test
    void directorySerializesBothKindsWithoutConflatingSameNumericId() throws Exception {
        when(directory.getContacts(7L))
                .thenReturn(new ContactDirectoryResponse(
                        LocalDate.of(2026, 10, 16),
                        "2026-10",
                        true,
                        11L,
                        List.of(new ContactPropertyResponse(11L, "건물 A"), new ContactPropertyResponse(12L, "빈 건물")),
                        List.of(
                                TenantContactItem.of(
                                        41L,
                                        "세입자",
                                        "01012345678",
                                        List.of(11L),
                                        ExternalContractType.ROOM,
                                        "101",
                                        null,
                                        ExternalTenantCollectionStatus.UNPAID),
                                ManagementContactItem.of(41L, "전기 업체", "0212345678", List.of(11L, 12L), "전기"))));
        mvc.perform(get("/v1/contacts").header(HttpHeaders.AUTHORIZATION, "Bearer access"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.asOfDate").value("2026-10-16"))
                .andExpect(jsonPath("$.properties.length()").value(2))
                .andExpect(jsonPath("$.items.length()").value(2))
                .andExpect(jsonPath("$.items[0].type").value("TENANT"))
                .andExpect(jsonPath("$.items[0].tenantId").value(41))
                .andExpect(jsonPath("$.items[1].type").value("MANAGEMENT"))
                .andExpect(jsonPath("$.items[1].managementContactId").value(41))
                .andExpect(jsonPath("$.items[1].tenantId").doesNotExist())
                .andExpect(jsonPath("$.items[1].collectionStatus").doesNotExist());
        verify(directory).getContacts(7L);
        verifyNoInteractions(contacts);
    }

    @Test
    void createAndPatchForwardBodyAndAuthenticatedOwner() throws Exception {
        when(contacts.createManagementContact(eq(7L), any())).thenReturn(41L);
        mvc.perform(post("/v1/management-contacts")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer access")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                        {"name":"전기 업체","phone":"02-1234-5678","propertyIds":[],"memo":"방문 전 전화"}
                        """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.managementContactId").value(41));
        verify(contacts)
                .createManagementContact(
                        7L, new CreateManagementContactCommand("전기 업체", "02-1234-5678", null, "방문 전 전화", List.of()));
        when(contacts.updateManagementContact(eq(7L), eq(41L), any())).thenReturn(detail());
        mvc.perform(patch("/v1/management-contacts/41")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer access")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"clearMemo\":true,\"propertyIds\":[]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.managementContactId").value(41));
        verify(contacts)
                .updateManagementContact(
                        7L, 41L, new UpdateManagementContactCommand(null, null, null, null, null, true, List.of()));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "{}",
                "{\"name\":\"업체\",\"phone\":\"1588\"}",
                "{\"name\":\"업체\",\"phone\":\"1588\",\"propertyIds\":null}"
            })
    void creationRequiresPropertyArrayEvenWhenEmptyIsAllowed(String body) throws Exception {
        mvc.perform(post("/v1/management-contacts")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer access")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(contacts);
    }

    @Test
    void detailAndDeleteUseAuthenticatedOwnerAndNormalNotFoundProblem() throws Exception {
        when(contacts.getManagementContact(7L, 41L)).thenReturn(detail());
        mvc.perform(get("/v1/management-contacts/41").header(HttpHeaders.AUTHORIZATION, "Bearer access"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.phone").value("0212345678"));
        mvc.perform(delete("/v1/management-contacts/41").header(HttpHeaders.AUTHORIZATION, "Bearer access"))
                .andExpect(status().isNoContent());
        verify(contacts).deleteManagementContact(7L, 41L);
        when(contacts.getManagementContact(7L, 99L))
                .thenThrow(BusinessException.of(ErrorCode.MANAGEMENT_CONTACT_NOT_FOUND));
        mvc.perform(get("/v1/management-contacts/99").header(HttpHeaders.AUTHORIZATION, "Bearer access"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.type").value("/problems/management-contact-not-found"));
    }

    private ManagementContactResponse detail() {
        LocalDateTime time = LocalDateTime.of(2026, 10, 16, 12, 0);
        return new ManagementContactResponse(41L, "전기 업체", "0212345678", "전기", null, List.of(), time, time);
    }
}

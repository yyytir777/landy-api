package com.landy.apis.rental.contract.presentation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.ContentDisposition;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.landy.usecases.auth.application.AuthUseCase;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;
import com.landy.usecases.rental.contract.application.ContractPdfDownloadUseCase;
import com.landy.usecases.rental.contract.application.dto.ContractPdfDownload;
import com.landy.web.auth.presentation.AuthArgumentResolver;
import com.landy.web.auth.presentation.AuthInterceptor;
import com.landy.web.global.exception.GlobalExceptionHandler;

class ContractPdfControllerTest {
    private final AuthUseCase auth = mock(AuthUseCase.class);
    private final ContractPdfDownloadUseCase useCase = mock(ContractPdfDownloadUseCase.class);
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        when(auth.authenticate("access", false)).thenReturn(1L);
        mvc = MockMvcBuilders.standaloneSetup(new ContractPdfController(useCase))
                .setCustomArgumentResolvers(new AuthArgumentResolver())
                .setControllerAdvice(new GlobalExceptionHandler(false))
                .addInterceptors(new AuthInterceptor(auth))
                .build();
    }

    @Test
    void returnsPdfAttachmentForAuthenticatedUser() throws Exception {
        byte[] bytes = "%PDF-test".getBytes(java.nio.charset.StandardCharsets.US_ASCII);
        when(useCase.download(1L, 31L)).thenReturn(new ContractPdfDownload(bytes, "임대차계약서-303호.pdf"));
        mvc.perform(get("/v1/tenants/31/contract.pdf").header("Authorization", "Bearer access"))
                .andExpect(status().isOk())
                .andExpect(content().contentType("application/pdf"))
                .andExpect(content().bytes(bytes))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(result -> assertThat(
                                ContentDisposition.parse(result.getResponse().getHeader("Content-Disposition"))
                                        .getFilename())
                        .isEqualTo("임대차계약서-303호.pdf"));
        verify(useCase).download(1L, 31L);
    }

    @Test
    void returnsOwnershipErrorAsProblemDetail() throws Exception {
        when(useCase.download(1L, 31L)).thenThrow(BusinessException.of(ErrorCode.TENANT_FORBIDDEN));
        mvc.perform(get("/v1/tenants/31/contract.pdf").header("Authorization", "Bearer access"))
                .andExpect(status().isForbidden())
                .andExpect(content().contentType("application/problem+json"));
    }
}

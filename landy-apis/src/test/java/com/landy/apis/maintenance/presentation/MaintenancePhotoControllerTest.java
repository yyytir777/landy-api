package com.landy.apis.maintenance.presentation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.landy.usecases.auth.application.AuthUseCase;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;
import com.landy.usecases.maintenance.application.MaintenancePhotoUseCase;
import com.landy.usecases.maintenance.application.dto.MaintenancePhotoResponse;
import com.landy.usecases.maintenance.application.dto.MaintenancePhotoUploadCommand;
import com.landy.usecases.maintenance.application.dto.MaintenancePhotoUploadResponse;
import com.landy.web.auth.presentation.AuthArgumentResolver;
import com.landy.web.auth.presentation.AuthInterceptor;
import com.landy.web.global.exception.GlobalExceptionHandler;

@ExtendWith(MockitoExtension.class)
class MaintenancePhotoControllerTest {

    @Mock
    private AuthUseCase authUseCase;

    @Mock
    private MaintenancePhotoUseCase maintenancePhotoUseCase;

    private MockMvc mvc;
    private final String path = "/v1/maintenance-requests/11/photos";

    @BeforeEach
    void setup() {
        lenient().when(authUseCase.authenticate("owner", false)).thenReturn(1L);
        lenient().when(authUseCase.authenticate("other", false)).thenReturn(2L);
        mvc = MockMvcBuilders.standaloneSetup(new MaintenancePhotoController(maintenancePhotoUseCase))
                .setCustomArgumentResolvers(new AuthArgumentResolver())
                .setControllerAdvice(new GlobalExceptionHandler(false))
                .addInterceptors(new AuthInterceptor(authUseCase))
                .build();
    }

    @Test
    void directUploadAndBodylessCompletionExposeOnlyApprovedContract() throws Exception {
        MaintenancePhotoUploadCommand command = new MaintenancePhotoUploadCommand("image/png", 9L);
        given(maintenancePhotoUseCase.issueUpload(1L, 11L, command))
                .willReturn(new MaintenancePhotoUploadResponse(
                        31L,
                        "PUT",
                        "https://private.example/upload",
                        Map.of("if-none-match", "*", "content-type", "image/png", "content-length", "9"),
                        Instant.parse("2026-09-30T00:05:00Z")));
        given(maintenancePhotoUseCase.complete(2L, 11L, 31L))
                .willThrow(BusinessException.of(ErrorCode.MAINTENANCE_FORBIDDEN));
        given(maintenancePhotoUseCase.complete(1L, 11L, 31L))
                .willReturn(MaintenancePhotoResponse.of(31L, "image/png", 9, LocalDateTime.of(2026, 9, 30, 9, 0)));
        mvc.perform(post(path + "/upload-url")
                        .header("Authorization", "Bearer owner")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"contentType\":\"image/png\",\"sizeBytes\":9}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.photoId").value(31))
                .andExpect(jsonPath("$.method").value("PUT"))
                .andExpect(jsonPath("$.headers.if-none-match").value("*"))
                .andExpect(jsonPath("$.uploadUrl").value("https://private.example/upload"))
                .andExpect(jsonPath("$.expiresAt").exists());
        verify(maintenancePhotoUseCase).issueUpload(1L, 11L, command);
        mvc.perform(post(path + "/31/complete").header("Authorization", "Bearer other"))
                .andExpect(status().isForbidden());
        String completed = mvc.perform(post(path + "/31/complete").header("Authorization", "Bearer owner"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.photoId").value(31))
                .andExpect(jsonPath("$.contentType").value("image/png"))
                .andExpect(jsonPath("$.sizeBytes").value(9))
                .andExpect(jsonPath("$.createdAt").exists())
                .andReturn()
                .getResponse()
                .getContentAsString();
        assertThat(completed).doesNotContain("storageKey", "versionId", "uploadUrl");
    }

    @Test
    void missingFieldsAndBusinessRejectionHaveDistinctClientErrors() throws Exception {
        given(maintenancePhotoUseCase.issueUpload(eq(1L), eq(11L), any()))
                .willThrow(BusinessException.of(ErrorCode.MAINTENANCE_PHOTO_INVALID));
        mvc.perform(post(path + "/upload-url")
                        .header("Authorization", "Bearer owner")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post(path + "/upload-url")
                        .header("Authorization", "Bearer owner")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"contentType\":\"application/pdf\",\"sizeBytes\":9}"))
                .andExpect(status().isUnprocessableContent());
    }
}

package com.landy.apis.bootstrap.presentation;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.landy.usecases.bootstrap.application.AppBootstrapUseCase;
import com.landy.usecases.bootstrap.application.dto.AppBootstrapCommand;
import com.landy.usecases.bootstrap.application.dto.AppBootstrapResponse;
import com.landy.web.global.exception.GlobalExceptionHandler;

@ExtendWith(MockitoExtension.class)
class AppBootstrapControllerTest {

    @Mock
    private AppBootstrapUseCase appBootstrapUseCase;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.standaloneSetup(new AppBootstrapController(appBootstrapUseCase))
                .setControllerAdvice(new GlobalExceptionHandler(false))
                .build();
    }

    @Test
    void returnsNoneForLatestBuild() throws Exception {
        when(appBootstrapUseCase.bootstrap(any())).thenReturn(AppBootstrapResponse.none());
        mockMvc.perform(
                        post("/app/bootstrap")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        "{\"platform\":\"android\",\"appVersion\":\"1.0.5\",\"buildNumber\":15,\"osVersion\":\"14\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.appUpdate.type").value("none"))
                .andExpect(jsonPath("$.appUpdate.storeUrl").doesNotExist());
        verify(appBootstrapUseCase).bootstrap(new AppBootstrapCommand("android", "1.0.5", 15, "14"));
    }
}

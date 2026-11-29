package com.landy.apis.feedback.presentation;

import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.landy.usecases.auth.application.AuthUseCase;
import com.landy.usecases.feedback.application.FeedbackUseCase;
import com.landy.usecases.feedback.application.dto.ContractRegistrationCancelFeedbackCommand;
import com.landy.usecases.feedback.application.type.ExternalContractRegistrationCancelReason;
import com.landy.web.auth.presentation.AuthArgumentResolver;
import com.landy.web.auth.presentation.AuthInterceptor;
import com.landy.web.global.exception.GlobalExceptionHandler;

@ExtendWith(MockitoExtension.class)
class ContractRegistrationCancelFeedbackControllerTest {

    @Mock
    private FeedbackUseCase feedbackUseCase;

    @Mock
    private AuthUseCase authUseCase;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        lenient().when(authUseCase.authenticate("access", false)).thenReturn(7L);
        mockMvc = MockMvcBuilders.standaloneSetup(new FeedbackController(feedbackUseCase))
                .setCustomArgumentResolvers(new AuthArgumentResolver())
                .setControllerAdvice(new GlobalExceptionHandler(false))
                .addInterceptors(new AuthInterceptor(authUseCase))
                .build();
    }

    @Test
    void 계약_ID없이_취소_의견을_인증된_사용자의_Command로_전달한다() throws Exception {
        submit("{\"reason\":\"INFORMATION_NOT_READY\",\"reasonDetail\":\"자료를 찾는 중이에요\"}")
                .andExpect(status().isNoContent());

        verify(feedbackUseCase)
                .submitContractRegistrationCancel(
                        7L,
                        new ContractRegistrationCancelFeedbackCommand(
                                ExternalContractRegistrationCancelReason.INFORMATION_NOT_READY, "자료를 찾는 중이에요"));
    }

    @Test
    void 선택과_직접입력은_각각_비울_수_있다() throws Exception {
        submit("{}").andExpect(status().isNoContent());
        submit("{\"reasonDetail\":\"문구만 남길게요\"}").andExpect(status().isNoContent());
        submit("{\"reason\":\"OTHER\"}").andExpect(status().isNoContent());

        verify(feedbackUseCase)
                .submitContractRegistrationCancel(7L, new ContractRegistrationCancelFeedbackCommand(null, null));
        verify(feedbackUseCase)
                .submitContractRegistrationCancel(7L, new ContractRegistrationCancelFeedbackCommand(null, "문구만 남길게요"));
        verify(feedbackUseCase)
                .submitContractRegistrationCancel(
                        7L,
                        new ContractRegistrationCancelFeedbackCommand(
                                ExternalContractRegistrationCancelReason.OTHER, null));
    }

    @Test
    void 지원하지_않는_사유와_501자_의견은_업무_호출전에_거절한다() throws Exception {
        submit("{\"reason\":\"UNKNOWN\"}").andExpect(status().isBadRequest());
        submit("{\"reasonDetail\":\"" + "가".repeat(501) + "\"}").andExpect(status().isBadRequest());

        verifyNoInteractions(feedbackUseCase);
    }

    private ResultActions submit(String body) throws Exception {
        return mockMvc.perform(post("/v1/feedbacks/contract-registration-cancellations")
                .header(HttpHeaders.AUTHORIZATION, "Bearer access")
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }
}

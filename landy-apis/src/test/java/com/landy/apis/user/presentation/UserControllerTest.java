package com.landy.apis.user.presentation;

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
import com.landy.usecases.notification.application.device.FcmTokenUseCase;
import com.landy.usecases.user.application.UserUseCase;
import com.landy.usecases.user.application.dto.UpdateNotificationSettingsCommand;
import com.landy.usecases.user.application.dto.UserNotificationSettingsResponse;
import com.landy.usecases.user.application.dto.UserWithdrawalCommand;
import com.landy.usecases.user.application.type.ExternalWithdrawalReason;
import com.landy.web.auth.presentation.AuthArgumentResolver;
import com.landy.web.auth.presentation.AuthInterceptor;
import com.landy.web.global.exception.GlobalExceptionHandler;

@ExtendWith(MockitoExtension.class)
class UserControllerTest {

    @Mock
    private UserUseCase userUseCase;

    @Mock
    private FcmTokenUseCase fcmTokenUseCase;

    @Mock
    private AuthUseCase authUseCase;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        lenient().when(authUseCase.authenticate("access", false)).thenReturn(1L);
        mockMvc = MockMvcBuilders.standaloneSetup(new UserController(userUseCase, fcmTokenUseCase))
                .setCustomArgumentResolvers(new AuthArgumentResolver())
                .setControllerAdvice(new GlobalExceptionHandler(false))
                .addInterceptors(new AuthInterceptor(authUseCase))
                .build();
    }

    @Test
    void getNotificationSettingsReturnsOnlyMasterToggles() throws Exception {
        UserNotificationSettingsResponse response = UserNotificationSettingsResponse.of(true, true, true, false, true);
        when(userUseCase.getNotificationSettings(1L)).thenReturn(response);
        mockMvc.perform(get("/v1/me/notification").header(HttpHeaders.AUTHORIZATION, "Bearer access"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.notifyDue").value(true))
                .andExpect(jsonPath("$.notifyOverdue").value(true))
                .andExpect(jsonPath("$.notifyContractExpiry").value(true))
                .andExpect(jsonPath("$.notifyContractStart").value(false))
                .andExpect(jsonPath("$.alimtalkEnabled").value(true))
                .andExpect(jsonPath("$.overdueReminderDays").doesNotExist());
        verify(userUseCase).getNotificationSettings(1L);
    }

    @Test
    void patchNotificationSettingsKeepsTenantAlimtalkIndependentInCommand() throws Exception {
        when(userUseCase.updateNotificationSettings(eq(1L), any()))
                .thenReturn(UserNotificationSettingsResponse.of(true, true, true, false, false));
        patchSettings("{\"alimtalkEnabled\":false}")
                .andExpect(jsonPath("$.alimtalkEnabled").value(false))
                .andExpect(jsonPath("$.notifyDue").value(true));
        verify(userUseCase)
                .updateNotificationSettings(1L, new UpdateNotificationSettingsCommand(null, null, null, null, false));
    }

    @Test
    void patchNotificationSettingsIgnoresRemovedLegacyReminderDaysField() throws Exception {
        when(userUseCase.updateNotificationSettings(eq(1L), any()))
                .thenReturn(UserNotificationSettingsResponse.of(true, true, true, false, true));
        patchSettings("{\"notifyOverdue\":true,\"overdueReminderDays\":[]}")
                .andExpect(jsonPath("$.notifyOverdue").value(true))
                .andExpect(jsonPath("$.overdueReminderDays").doesNotExist());
        verify(userUseCase)
                .updateNotificationSettings(1L, new UpdateNotificationSettingsCommand(null, true, null, null, null));
    }

    @Test
    void patchContractStartSendsOnlyTheRequestedFlagAndReturnsCanonicalSettings() throws Exception {
        when(userUseCase.updateNotificationSettings(eq(1L), any()))
                .thenReturn(UserNotificationSettingsResponse.of(true, true, true, true, true));

        patchSettings("{\"notifyContractStart\":true}")
                .andExpect(jsonPath("$.notifyContractStart").value(true))
                .andExpect(jsonPath("$.notifyContractExpiry").value(true));

        verify(userUseCase)
                .updateNotificationSettings(1L, new UpdateNotificationSettingsCommand(null, null, null, true, null));
    }

    private ResultActions patchSettings(String body) throws Exception {
        return mockMvc.perform(patch("/v1/me/notification")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer access")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk());
    }

    @Test
    void 선택한_탈퇴_사유와_직접입력을_인증한_사용자의_Command로_전달한다() throws Exception {
        withdraw("{\"reason\":\"MISSING_FEATURES\",\"reasonDetail\":\"  엑셀 내보내기가 필요해요  \"}")
                .andExpect(status().isNoContent());

        verify(userUseCase)
                .deleteMe(
                        1L, new UserWithdrawalCommand(ExternalWithdrawalReason.MISSING_FEATURES, "  엑셀 내보내기가 필요해요  "));
    }

    @Test
    void 탈퇴_사유와_직접입력은_각각_생략할_수_있다() throws Exception {
        withdraw("{}").andExpect(status().isNoContent());
        withdraw("{\"reasonDetail\":\"의견만 남길게요\"}").andExpect(status().isNoContent());
        withdraw("{\"reason\":\"OTHER\"}").andExpect(status().isNoContent());

        verify(userUseCase).deleteMe(1L, new UserWithdrawalCommand(null, null));
        verify(userUseCase).deleteMe(1L, new UserWithdrawalCommand(null, "의견만 남길게요"));
        verify(userUseCase).deleteMe(1L, new UserWithdrawalCommand(ExternalWithdrawalReason.OTHER, null));
    }

    @Test
    void 잘못된_사유와_너무_긴_의견은_탈퇴를_실행하지_않는다() throws Exception {
        withdraw("{\"reason\":\"UNKNOWN\"}").andExpect(status().isBadRequest());
        withdraw("{\"reasonDetail\":\"" + "가".repeat(501) + "\"}").andExpect(status().isBadRequest());

        verifyNoInteractions(userUseCase);
    }

    @Test
    void 기존_본문없는_DELETE는_사유없이_탈퇴한다() throws Exception {
        mockMvc.perform(delete("/v1/me").header(HttpHeaders.AUTHORIZATION, "Bearer access"))
                .andExpect(status().isNoContent());

        verify(userUseCase).deleteMe(1L);
    }

    private ResultActions withdraw(String body) throws Exception {
        return mockMvc.perform(post("/v1/me/withdrawal")
                .header(HttpHeaders.AUTHORIZATION, "Bearer access")
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }
}

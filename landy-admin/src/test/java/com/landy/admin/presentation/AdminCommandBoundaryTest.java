package com.landy.admin.presentation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.lang.reflect.RecordComponent;
import java.util.Arrays;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.landy.admin.application.AdminBatchService;
import com.landy.admin.application.AdminFcmService;
import com.landy.admin.application.AdminFcmTokenService;
import com.landy.admin.application.AdminPropertyService;
import com.landy.admin.application.AdminTenantService;
import com.landy.admin.application.AdminUserService;
import com.landy.admin.application.dto.AdminFcmTopicSendCommand;
import com.landy.admin.application.dto.AdminUpdateBatchScheduleCommand;
import com.landy.admin.application.dto.AdminUpdateNotifySettingsCommand;
import com.landy.admin.application.dto.AdminUpdateSilentWakeupSubscriptionCommand;
import com.landy.admin.application.dto.AdminUpdateTenantCommand;
import com.landy.admin.application.dto.AdminUpdateUserRoleCommand;
import com.landy.admin.domain.type.UserRole;
import com.landy.admin.global.auth.AdminRequestAttributes;
import com.landy.admin.global.auth.AdminUserIdArgumentResolver;
import com.landy.admin.global.exception.AdminExceptionHandler;

/** JSON 검증·미전달 값·인증 주체가 application 입력으로 바뀌어도 유지되는지 확인한다. */
@ExtendWith(MockitoExtension.class)
class AdminCommandBoundaryTest {

    @Mock
    private AdminBatchService batches;

    @Mock
    private AdminTenantService tenants;

    @Mock
    private AdminUserService users;

    @Mock
    private AdminPropertyService properties;

    @Mock
    private AdminFcmTokenService tokens;

    @Mock
    private AdminFcmService fcm;

    private MockMvc mvc;

    @BeforeEach
    void setup() {
        mvc = MockMvcBuilders.standaloneSetup(
                        new AdminBatchController(batches),
                        new AdminTenantController(tenants),
                        new AdminUserController(users, properties),
                        new AdminFcmTokenController(tokens),
                        new AdminFcmController(fcm))
                .setCustomArgumentResolvers(new AdminUserIdArgumentResolver())
                .setControllerAdvice(new AdminExceptionHandler(false))
                .build();
    }

    @Test
    void scheduleChangeKeepsCronAndExplicitDisable() throws Exception {
        mvc.perform(patch("/v1/admin/batch/schedules/DAILY_NOTIFICATION")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"cronExpression\":\"0 30 8 * * *\",\"enabled\":false}"))
                .andExpect(status().isOk());
        verify(batches)
                .updateSchedule("DAILY_NOTIFICATION", new AdminUpdateBatchScheduleCommand("0 30 8 * * *", false));
    }

    @Test
    void tenantPatchPreservesOmittedFieldsZeroFalseAndExplicitClear() throws Exception {
        mvc.perform(
                        patch("/v1/admin/tenants/42")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        "{\"rentPrice\":0,\"parkingEnabled\":false,\"clearVehicleNumber\":true,\"dueAlimtalkEnabled\":false}"))
                .andExpect(status().isOk());
        ArgumentCaptor<AdminUpdateTenantCommand> captor = ArgumentCaptor.forClass(AdminUpdateTenantCommand.class);
        verify(tenants).updateTenant(eq(42L), captor.capture(), eq(false));
        AdminUpdateTenantCommand command = captor.getValue();
        assertThat(command.rentPrice()).isZero();
        assertThat(command.parkingEnabled()).isFalse();
        assertThat(command.clearVehicleNumber()).isTrue();
        assertThat(command.contractType()).isNull();
        assertThat(command.name()).isNull();
        assertThat(command.phone()).isNull();
        assertThat(command.endDate()).isNull();
        // 관리자 수정은 종료일 삭제·임대인 알림 설정·건물 이동을 받지 않으므로 command에 그 입력 자체가 없다.
        assertThat(Arrays.stream(AdminUpdateTenantCommand.class.getRecordComponents())
                        .map(RecordComponent::getName))
                .doesNotContain("clearEndDate", "notifyEnabled", "propertyId");
    }

    @Test
    void invalidTenantBodyKeepsOriginalErrorCodeAndDoesNotReachService() throws Exception {
        mvc.perform(patch("/v1/admin/tenants/42")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"phone\":\"01012345678\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value("/problems/request-body-invalid"));
        verifyNoInteractions(tenants);
    }

    @Test
    void notificationPatchKeepsNullSeparateFromExplicitFalse() throws Exception {
        mvc.perform(patch("/v1/admin/users/42/notify-settings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"notifyDue\":false,\"notifyOverdue\":null,\"notifyContractStart\":true}"))
                .andExpect(status().isOk());
        verify(users).updateNotifySettings(42L, new AdminUpdateNotifySettingsCommand(false, null, null, true));
    }

    @Test
    void roleChangeUsesAuthenticatedActorAndPathTarget() throws Exception {
        mvc.perform(patch("/v1/admin/users/42/role")
                        .requestAttr(AdminRequestAttributes.ADMIN_USER_ID, 1L)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"role\":\"USER\"}"))
                .andExpect(status().isOk());
        verify(users).updateUserRole(1L, 42L, new AdminUpdateUserRoleCommand(UserRole.USER));
    }

    @Test
    void singleRequiredBooleanStillRejectsNullAndAcceptsFalse() throws Exception {
        mvc.perform(patch("/v1/admin/fcm-tokens/42/silent-wakeup-subscription")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value("/problems/request-body-invalid"));
        verifyNoInteractions(tokens);
        mvc.perform(patch("/v1/admin/fcm-tokens/42/silent-wakeup-subscription")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"subscribed\":false}"))
                .andExpect(status().isNoContent());
        verify(tokens).updateSilentWakeupSubscription(42L, new AdminUpdateSilentWakeupSubscriptionCommand(false));
    }

    @Test
    void nestedSubscriptionValuesAreValidatedBeforeConversion() throws Exception {
        mvc.perform(post("/v1/admin/fcm/topics/review/subscriptions")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"tokens\":[\"\"]}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value("/problems/request-body-invalid"));
        verifyNoInteractions(fcm);
    }

    @Test
    void nestedPushContentRetainsItsExistingDefaultsAndPathTopic() throws Exception {
        mvc.perform(post("/v1/admin/fcm/topics/review")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content\":{\"title\":\"제목\",\"body\":\"본문\"}}"))
                .andExpect(status().isOk());
        ArgumentCaptor<AdminFcmTopicSendCommand> captor = ArgumentCaptor.forClass(AdminFcmTopicSendCommand.class);
        verify(fcm).sendToTopic(eq("review"), captor.capture());
        assertThat(captor.getValue().content().title()).isEqualTo("제목");
        assertThat(captor.getValue().content().data()).isEmpty();
    }
}

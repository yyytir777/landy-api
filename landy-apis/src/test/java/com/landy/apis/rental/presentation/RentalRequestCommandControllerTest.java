package com.landy.apis.rental.presentation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.landy.apis.rental.property.presentation.PropertyController;
import com.landy.apis.rental.room.presentation.RoomMemoController;
import com.landy.apis.rental.tenant.presentation.TenantController;
import com.landy.usecases.auth.application.AuthUseCase;
import com.landy.usecases.rental.property.application.PropertyUseCase;
import com.landy.usecases.rental.property.application.dto.UpdatePropertyCommand;
import com.landy.usecases.rental.room.application.RoomMemoUseCase;
import com.landy.usecases.rental.room.application.dto.CreateRoomMemoCommand;
import com.landy.usecases.rental.room.application.dto.UpdateRoomMemoPinCommand;
import com.landy.usecases.rental.tenant.application.TenantBillingQueryUseCase;
import com.landy.usecases.rental.tenant.application.TenantUseCase;
import com.landy.usecases.rental.tenant.application.dto.CreateTenantCommand;
import com.landy.usecases.rental.tenant.application.dto.TenantNotificationCommand;
import com.landy.usecases.rental.tenant.application.dto.UpdateTenantCommand;
import com.landy.usecases.rental.tenant.application.type.ExternalBillingCycle;
import com.landy.usecases.rental.tenant.application.type.ExternalBillingTiming;
import com.landy.usecases.rental.tenant.application.type.ExternalContractType;
import com.landy.web.auth.presentation.AuthArgumentResolver;
import com.landy.web.auth.presentation.AuthInterceptor;
import com.landy.web.global.exception.GlobalExceptionHandler;

/** HTTP 기본값·미입력·명시 초기화와 인증 주체가 command 경계에서도 유지되는지 검증한다. */
@ExtendWith(MockitoExtension.class)
class RentalRequestCommandControllerTest {

    @Mock
    private TenantUseCase tenantUseCase;

    @Mock
    private TenantBillingQueryUseCase tenantBillingQueryUseCase;

    @Mock
    private PropertyUseCase propertyUseCase;

    @Mock
    private RoomMemoUseCase roomMemoUseCase;

    @Mock
    private AuthUseCase authUseCase;

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        // 인증 자체는 별도 검증한다. 여기서는 실제 HTTP 인터셉터와 공개 인증 계약으로 요청자 ID 전달을 검증한다.
        lenient().when(authUseCase.authenticate("access", false)).thenReturn(1L);
        mvc = MockMvcBuilders.standaloneSetup(
                        new TenantController(tenantUseCase, tenantBillingQueryUseCase),
                        new PropertyController(propertyUseCase),
                        new RoomMemoController(roomMemoUseCase))
                .setCustomArgumentResolvers(new AuthArgumentResolver())
                .setControllerAdvice(new GlobalExceptionHandler(false))
                .addInterceptors(new AuthInterceptor(authUseCase))
                .build();
    }

    @Test
    void tenantCreationPreservesLegacyDefaultsAndAuthenticatedOwner() throws Exception {
        mvc.perform(post("/v1/tenants")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer access")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"세입자","roomNumber":"101","phone":"010-1234-5678",
                                 "rentPrice":0,"depositAmount":0,"paymentDay":31,"startDate":"2026-09-01"}
                                """))
                .andExpect(status().isCreated());
        var command = ArgumentCaptor.forClass(CreateTenantCommand.class);
        verify(tenantUseCase).createTenant(eq(1L), command.capture());
        assertThat(command.getValue().billingTiming()).isEqualTo(ExternalBillingTiming.PREPAID);
        assertThat(command.getValue().rentBillingCycle()).isEqualTo(ExternalBillingCycle.MONTHLY);
        assertThat(command.getValue().contractType()).isEqualTo(ExternalContractType.ROOM);
        assertThat(command.getValue().maintenanceFee()).isNull();
        assertThat(command.getValue().notifyEnabled()).isNull();
        assertThat(command.getValue().parkingEnabled()).isNull();
        assertThat(command.getValue().dueAlimtalkEnabled()).isNull();
    }

    @Test
    void tenantPatchDistinguishesOmissionFromExplicitClearingAndFalse() throws Exception {
        for (String body : new String[] {"{}", """
                {"clearEndDate":true,"clearVehicleNumber":true,"notifyEnabled":false,"parkingEnabled":false,"contractType":"ROOM"}
                """}) {
            mvc.perform(patch("/v1/tenants/10")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer access")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body))
                    .andExpect(status().isOk());
        }
        var command = ArgumentCaptor.forClass(UpdateTenantCommand.class);
        verify(tenantUseCase, times(2)).updateTenant(eq(1L), eq(10L), command.capture());
        var omitted = command.getAllValues().getFirst();
        assertThat(omitted.contractType()).isNull();
        assertThat(omitted.clearEndDate()).isFalse();
        assertThat(omitted.clearVehicleNumber()).isNull();
        assertThat(omitted.notifyEnabled()).isNull();
        var clearing = command.getAllValues().getLast();
        assertThat(clearing.contractType()).isEqualTo(ExternalContractType.ROOM);
        assertThat(clearing.clearEndDate()).isTrue();
        assertThat(clearing.clearVehicleNumber()).isTrue();
        assertThat(clearing.notifyEnabled()).isFalse();
        assertThat(clearing.parkingEnabled()).isFalse();
        mvc.perform(patch("/v1/tenants/10")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer access")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"clearEndDate\":true,\"endDate\":\"2027-09-01\"}"))
                .andExpect(status().isBadRequest());
        verify(tenantUseCase, times(2)).updateTenant(eq(1L), eq(10L), any());
    }

    @Test
    void propertyAndMemoKeepNullableInputAndSingleFieldValidation() throws Exception {
        mvc.perform(patch("/v1/properties/3")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer access")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"건물\"}"))
                .andExpect(status().isOk());
        verify(propertyUseCase).updateProperty(1L, 3L, new UpdatePropertyCommand("건물", null));
        mvc.perform(post("/v1/rooms/5/memos")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer access")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"메모\"}"))
                .andExpect(status().isCreated());
        verify(roomMemoUseCase).createMemo(1L, 5L, new CreateRoomMemoCommand("메모", null));
        mvc.perform(patch("/v1/rooms/5/memos/7/pin")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer access")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"pinned\":false}"))
                .andExpect(status().isOk());
        verify(roomMemoUseCase).updateMemoPin(1L, 5L, 7L, new UpdateRoomMemoPinCommand(false));
        mvc.perform(patch("/v1/rooms/5/memos/7/pin")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer access")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isBadRequest());
        verify(roomMemoUseCase, times(1)).updateMemoPin(any(), any(), any(), any());
    }

    @Test
    void tenantNotificationSingleFieldBodyUsesACommand() throws Exception {
        mvc.perform(patch("/v1/tenants/10/notification")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer access")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"notifyEnabled\":false}"))
                .andExpect(status().isOk());
        verify(tenantUseCase).updateTenantNotification(1L, 10L, new TenantNotificationCommand(false));
    }
}

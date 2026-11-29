package com.landy.apis.rental.room.presentation;

import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.landy.usecases.auth.application.AuthUseCase;
import com.landy.usecases.rental.room.application.RoomUseCase;
import com.landy.usecases.rental.room.application.dto.CreateRoomCommand;
import com.landy.usecases.rental.room.application.dto.RoomCurrentTenantResponse;
import com.landy.usecases.rental.room.application.dto.RoomListResponse;
import com.landy.usecases.rental.room.application.dto.RoomResponse;
import com.landy.usecases.rental.room.application.dto.RoomTenantListResponse;
import com.landy.usecases.rental.room.application.dto.RoomTenantResponse;
import com.landy.usecases.rental.room.application.dto.UpdateRoomCommand;
import com.landy.usecases.rental.tenant.application.type.ExternalBillingCycle;
import com.landy.usecases.rental.tenant.application.type.ExternalBillingTiming;
import com.landy.usecases.rental.tenant.application.type.ExternalContractType;
import com.landy.usecases.rental.tenant.application.type.ExternalTenantContractStatus;
import com.landy.web.auth.presentation.AuthArgumentResolver;
import com.landy.web.auth.presentation.AuthInterceptor;
import com.landy.web.global.exception.GlobalExceptionHandler;
import com.landy.web.global.presentation.paging.PaginationArgumentResolver;

@ExtendWith(MockitoExtension.class)
class RoomControllerTest {

    @Mock
    private AuthUseCase authUseCase;

    @Mock
    private RoomUseCase roomUseCase;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        lenient().when(authUseCase.authenticate("access", false)).thenReturn(1L);
        mockMvc = MockMvcBuilders.standaloneSetup(
                        new RoomController(roomUseCase), new PropertyRoomController(roomUseCase))
                .setCustomArgumentResolvers(new AuthArgumentResolver(), new PaginationArgumentResolver())
                .setControllerAdvice(new GlobalExceptionHandler(false))
                .addInterceptors(new AuthInterceptor(authUseCase))
                .build();
    }

    @Test
    void createVacantRoomAppearsInListWithoutCurrentTenant() throws Exception {
        when(roomUseCase.createRoom(1L, 11L, new CreateRoomCommand("301"))).thenReturn(21L);
        RoomResponse vacantRoom = RoomResponse.of(21L, 11L, "301", null, false);
        when(roomUseCase.getRooms(1L, 11L)).thenReturn(new RoomListResponse(List.of(vacantRoom)));
        mockMvc.perform(post("/v1/properties/11/rooms")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer access")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"301\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.roomId").value(21));
        mockMvc.perform(get("/v1/properties/11/rooms").header(HttpHeaders.AUTHORIZATION, "Bearer access"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].name").value("301"))
                .andExpect(jsonPath("$.items[0].currentTenant").doesNotExist());
        verify(roomUseCase).createRoom(1L, 11L, new CreateRoomCommand("301"));
    }

    @Test
    void getRoomAndTenantTimelinePreserveRoomIdAndAsOfDate() throws Exception {
        RoomCurrentTenantResponse tenant =
                RoomCurrentTenantResponse.of(31L, "홍길동", LocalDate.of(2026, 6, 1), null, ExternalContractType.ROOM);
        when(roomUseCase.getRoom(1L, 21L)).thenReturn(RoomResponse.of(21L, 11L, "301", tenant, false));
        LocalDate asOfDate = LocalDate.of(2026, 7, 10);
        when(roomUseCase.getRoomTenants(1L, 21L, asOfDate)).thenReturn(new RoomTenantListResponse(asOfDate, List.of()));
        mockMvc.perform(get("/v1/rooms/21").header(HttpHeaders.AUTHORIZATION, "Bearer access"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.roomId").value(21))
                .andExpect(jsonPath("$.propertyId").value(11))
                .andExpect(jsonPath("$.currentTenant.tenantId").value(31));
        mockMvc.perform(get("/v1/rooms/21/tenants")
                        .param("asOfDate", "2026-07-10")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer access"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.asOfDate").value("2026-07-10"));
        verify(roomUseCase).getRoomTenants(1L, 21L, asOfDate);
    }

    @ParameterizedTest
    @CsvSource({"tenants,rentBillingCycle,YEARLY", "rental-contracts,rentChargeFrequency,ONE_TIME"})
    void timelineRoutesKeepTheSameContractIdWithTheirOwnFrequencyField(String path, String field, String value)
            throws Exception {
        LocalDate asOfDate = LocalDate.of(2026, 7, 10);
        RoomTenantResponse tenant = RoomTenantResponse.of(
                31L,
                11L,
                21L,
                "홍길동",
                "301",
                "010-1234-5678",
                8_000_000L,
                50_000L,
                0L,
                5,
                ExternalBillingTiming.PREPAID,
                ExternalBillingCycle.ONE_TIME,
                LocalDate.of(2026, 3, 20),
                LocalDate.of(2026, 11, 19),
                true,
                "2026-03",
                ExternalTenantContractStatus.CURRENT,
                ExternalContractType.ROOM,
                false,
                null);
        when(roomUseCase.getRoomTenants(1L, 21L, asOfDate))
                .thenReturn(new RoomTenantListResponse(asOfDate, List.of(tenant)));
        mockMvc.perform(get("/v1/rooms/21/" + path)
                        .param("asOfDate", "2026-07-10")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer access"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].tenantId").value(31))
                .andExpect(jsonPath("$.items[0].rentPrice").value(8_000_000))
                .andExpect(jsonPath("$.items[0]." + field).value(value));
    }

    @Test
    void roomRenameDelegatesCommandAndReturnsCurrentTenant() throws Exception {
        RoomCurrentTenantResponse tenant =
                RoomCurrentTenantResponse.of(31L, "홍길동", LocalDate.of(2026, 6, 1), null, ExternalContractType.ROOM);
        when(roomUseCase.updateRoom(1L, 21L, new UpdateRoomCommand("301호")))
                .thenReturn(RoomResponse.of(21L, 11L, "301호", tenant, false));
        mockMvc.perform(patch("/v1/rooms/21")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer access")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"301호\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("301호"))
                .andExpect(jsonPath("$.currentTenant.tenantId").value(31));
        verify(roomUseCase).updateRoom(1L, 21L, new UpdateRoomCommand("301호"));
    }

    @Test
    void deleteRoomReturnsNoContent() throws Exception {
        mockMvc.perform(delete("/v1/rooms/22").header(HttpHeaders.AUTHORIZATION, "Bearer access"))
                .andExpect(status().isNoContent());
        verify(roomUseCase).deleteRoom(1L, 22L);
    }
}

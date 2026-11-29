package com.landy.apis.rental.room.presentation;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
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
import java.time.LocalDateTime;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.landy.usecases.auth.application.AuthUseCase;
import com.landy.usecases.rental.room.application.RoomMemoUseCase;
import com.landy.usecases.rental.room.application.dto.CreateRoomMemoCommand;
import com.landy.usecases.rental.room.application.dto.RoomMemoListResponse;
import com.landy.usecases.rental.room.application.dto.RoomMemoPinResponse;
import com.landy.usecases.rental.room.application.dto.RoomMemoResponse;
import com.landy.usecases.rental.room.application.dto.RoomMemoTenantSnapshotResponse;
import com.landy.usecases.rental.room.application.dto.UpdateRoomMemoCommand;
import com.landy.usecases.rental.room.application.dto.UpdateRoomMemoPinCommand;
import com.landy.usecases.rental.tenant.application.type.ExternalBillingCycle;
import com.landy.usecases.rental.tenant.application.type.ExternalBillingTiming;
import com.landy.web.auth.presentation.AuthArgumentResolver;
import com.landy.web.auth.presentation.AuthInterceptor;
import com.landy.web.global.exception.GlobalExceptionHandler;
import com.landy.web.global.presentation.paging.PaginationArgumentResolver;

@ExtendWith(MockitoExtension.class)
class RoomMemoControllerTest {

    @Mock
    private AuthUseCase authUseCase;

    @Mock
    private RoomMemoUseCase roomMemoUseCase;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        lenient().when(authUseCase.authenticate("access", false)).thenReturn(1L);
        mockMvc = MockMvcBuilders.standaloneSetup(new RoomMemoController(roomMemoUseCase))
                .setCustomArgumentResolvers(new AuthArgumentResolver(), new PaginationArgumentResolver())
                .setControllerAdvice(new GlobalExceptionHandler(false))
                .addInterceptors(new AuthInterceptor(authUseCase))
                .build();
    }

    @ParameterizedTest
    @EnumSource(ExternalBillingCycle.class)
    void memoWithTenantSnapshotPreservesPublicFields(ExternalBillingCycle cycle) throws Exception {
        RoomMemoTenantSnapshotResponse snapshot = RoomMemoTenantSnapshotResponse.of(
                31L,
                "홍길동",
                "01012345678",
                500000L,
                50000L,
                10000000L,
                10,
                ExternalBillingTiming.PREPAID,
                cycle,
                LocalDate.of(2026, 6, 1),
                null);
        RoomMemoResponse memo = RoomMemoResponse.of(
                41L,
                "벽지 곰팡이 발견",
                null,
                LocalDateTime.of(2026, 7, 10, 12, 0),
                LocalDateTime.of(2026, 7, 10, 12, 0),
                snapshot);
        when(roomMemoUseCase.getMemos(eq(1L), eq(21L), any()))
                .thenReturn(new RoomMemoListResponse(List.of(memo), 1, 10, false));
        mockMvc.perform(get("/v1/rooms/21/memos").header(HttpHeaders.AUTHORIZATION, "Bearer access"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].content").value("벽지 곰팡이 발견"))
                .andExpect(jsonPath("$.items[0].tenantSnapshot.tenantId").value(31))
                .andExpect(jsonPath("$.items[0].tenantSnapshot.name").value("홍길동"))
                .andExpect(jsonPath("$.items[0].tenantSnapshot.rentPrice").value(500000))
                .andExpect(jsonPath("$.items[0].tenantSnapshot.depositAmount").value(10000000))
                .andExpect(jsonPath("$.items[0].tenantSnapshot.startDate").value("2026-06-01"))
                .andExpect(jsonPath("$.items[0].tenantSnapshot.rentChargeFrequency")
                        .value(cycle.name()))
                .andExpect(jsonPath("$.items[0].tenantSnapshot.rentBillingCycle")
                        .value(cycle == ExternalBillingCycle.ONE_TIME ? "YEARLY" : "MONTHLY"))
                .andExpect(jsonPath("$.page").value(1))
                .andExpect(jsonPath("$.size").value(10))
                .andExpect(jsonPath("$.hasNext").value(false));
    }

    @Test
    void memoWithoutTenantHasNoSnapshot() throws Exception {
        RoomMemoResponse memo = RoomMemoResponse.of(
                41L,
                "보일러 점검 예정",
                null,
                LocalDateTime.of(2026, 7, 10, 12, 0),
                LocalDateTime.of(2026, 7, 10, 12, 0),
                null);
        when(roomMemoUseCase.getMemos(eq(1L), eq(21L), any()))
                .thenReturn(new RoomMemoListResponse(List.of(memo), 1, 10, false));
        mockMvc.perform(get("/v1/rooms/21/memos").header(HttpHeaders.AUTHORIZATION, "Bearer access"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].tenantSnapshot").doesNotExist());
    }

    @Test
    void memoCreationPreservesOptionalTenantAndOwner() throws Exception {
        when(roomMemoUseCase.createMemo(eq(1L), eq(21L), any())).thenReturn(41L);
        mockMvc.perform(post("/v1/rooms/21/memos")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer access")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"메모\",\"tenantId\":31}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.roomMemoId").value(41));
        verify(roomMemoUseCase).createMemo(1L, 21L, new CreateRoomMemoCommand("메모", 31L));
    }

    @Test
    void updateMemoChangesContentCommandOnly() throws Exception {
        RoomMemoResponse response = RoomMemoResponse.of(
                41L, "보수 완료", null, LocalDateTime.of(2026, 7, 10, 12, 0), LocalDateTime.of(2026, 7, 10, 12, 1), null);
        when(roomMemoUseCase.updateMemo(eq(1L), eq(21L), eq(41L), any())).thenReturn(response);
        mockMvc.perform(patch("/v1/rooms/21/memos/41")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer access")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"보수 완료\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content").value("보수 완료"))
                .andExpect(jsonPath("$.pinnedAt").doesNotExist());
        verify(roomMemoUseCase).updateMemo(1L, 21L, 41L, new UpdateRoomMemoCommand("보수 완료"));
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void pinCommandKeepsBooleanAndNullableTimestamp(boolean pinned) throws Exception {
        LocalDateTime pinnedAt = pinned ? LocalDateTime.of(2026, 7, 10, 12, 1) : null;
        when(roomMemoUseCase.updateMemoPin(eq(1L), eq(21L), eq(41L), any()))
                .thenReturn(new RoomMemoPinResponse(41L, pinnedAt));
        mockMvc.perform(patch("/v1/rooms/21/memos/41/pin")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer access")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"pinned\":%s}".formatted(pinned)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.roomMemoId").value(41));
        verify(roomMemoUseCase).updateMemoPin(1L, 21L, 41L, new UpdateRoomMemoPinCommand(pinned));
    }

    @Test
    void deleteMemoDelegatesIdentifiersAndReturnsNoContent() throws Exception {
        mockMvc.perform(delete("/v1/rooms/21/memos/41").header(HttpHeaders.AUTHORIZATION, "Bearer access"))
                .andExpect(status().isNoContent());
        verify(roomMemoUseCase).deleteMemo(1L, 21L, 41L);
    }
}

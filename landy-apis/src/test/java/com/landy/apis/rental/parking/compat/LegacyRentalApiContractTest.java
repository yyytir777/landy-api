package com.landy.apis.rental.parking.compat;

import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.skyscreamer.jsonassert.JSONAssert;
import org.skyscreamer.jsonassert.JSONCompareMode;
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.landy.apis.rental.property.presentation.PropertyController;
import com.landy.apis.rental.room.presentation.PropertyRoomController;
import com.landy.apis.rental.room.presentation.RoomController;
import com.landy.apis.rental.tenant.presentation.TenantController;
import com.landy.usecases.auth.application.AuthUseCase;
import com.landy.usecases.rental.property.application.PropertyUseCase;
import com.landy.usecases.rental.property.application.dto.PropertyListResponse;
import com.landy.usecases.rental.property.application.dto.PropertyResponse;
import com.landy.usecases.rental.room.application.RoomUseCase;
import com.landy.usecases.rental.room.application.dto.RoomCurrentTenantResponse;
import com.landy.usecases.rental.room.application.dto.RoomListResponse;
import com.landy.usecases.rental.room.application.dto.RoomResponse;
import com.landy.usecases.rental.tenant.application.TenantBillingQueryUseCase;
import com.landy.usecases.rental.tenant.application.TenantUseCase;
import com.landy.usecases.rental.tenant.application.dto.TenantListResponse;
import com.landy.usecases.rental.tenant.application.dto.TenantResponse;
import com.landy.usecases.rental.tenant.application.type.ExternalBillingCycle;
import com.landy.usecases.rental.tenant.application.type.ExternalBillingTiming;
import com.landy.usecases.rental.tenant.application.type.ExternalContractType;
import com.landy.web.auth.presentation.AuthArgumentResolver;
import com.landy.web.auth.presentation.AuthInterceptor;
import com.landy.web.global.exception.GlobalExceptionHandler;

/** 공개 결과 DTO가 기존 앱의 엄격한 JSON 응답 계약을 유지하는지 검증한다. */
class LegacyRentalApiContractTest {

    private MockMvc mockMvc;
    private final String bearer = "Bearer access";
    private final Long propertyId = 11L;
    private final Long roomId = 21L;
    private final Long tenantId = 31L;

    @BeforeEach
    void setUp() {
        AuthUseCase authUseCase = mock(AuthUseCase.class);
        PropertyUseCase propertyUseCase = mock(PropertyUseCase.class);
        RoomUseCase roomUseCase = mock(RoomUseCase.class);
        TenantUseCase tenantUseCase = mock(TenantUseCase.class);
        TenantBillingQueryUseCase tenantBillingQueryUseCase = mock(TenantBillingQueryUseCase.class);
        lenient().when(authUseCase.authenticate("access", false)).thenReturn(1L);
        PropertyResponse property = PropertyResponse.of(propertyId, "내 건물", "서울시 강남구", null, null);
        lenient().when(propertyUseCase.getProperties(1L)).thenReturn(PropertyListResponse.of(List.of(property)));
        lenient().when(propertyUseCase.getProperty(1L, propertyId)).thenReturn(property);
        TenantResponse tenant = TenantResponse.of(
                tenantId,
                propertyId,
                roomId,
                "홍길동",
                "101",
                "010-1234-5678",
                500000L,
                50000L,
                10000000L,
                5,
                ExternalBillingTiming.PREPAID,
                ExternalBillingCycle.MONTHLY,
                LocalDate.of(2026, 6, 1),
                LocalDate.of(2027, 5, 31),
                true,
                "2026-06",
                ExternalContractType.ROOM,
                false,
                null,
                false);
        lenient().when(tenantUseCase.getTenants(1L, null)).thenReturn(new TenantListResponse(List.of(tenant)));
        lenient().when(tenantUseCase.getTenant(1L, tenantId)).thenReturn(tenant);
        RoomCurrentTenantResponse currentTenant = RoomCurrentTenantResponse.of(
                tenantId, "홍길동", LocalDate.of(2026, 6, 1), LocalDate.of(2027, 5, 31), ExternalContractType.ROOM);
        RoomResponse room = RoomResponse.of(roomId, propertyId, "101", currentTenant, false);
        lenient().when(roomUseCase.getRooms(1L, propertyId)).thenReturn(new RoomListResponse(List.of(room)));
        lenient().when(roomUseCase.getRoom(1L, roomId)).thenReturn(room);
        mockMvc = MockMvcBuilders.standaloneSetup(
                        new PropertyController(propertyUseCase),
                        new PropertyRoomController(roomUseCase),
                        new RoomController(roomUseCase),
                        new TenantController(tenantUseCase, tenantBillingQueryUseCase))
                .setCustomArgumentResolvers(new AuthArgumentResolver())
                .setControllerAdvice(new GlobalExceptionHandler(false))
                .addInterceptors(new AuthInterceptor(authUseCase))
                .build();
    }

    @Test
    void propertyResponsesHaveNoAssetType() throws Exception {
        String listBody = bodyOf("/v1/properties");
        String detailBody = bodyOf("/v1/properties/" + propertyId);

        JSONAssert.assertEquals("""
                {"items":[{"propertyId":%d,"name":"내 건물","address":"서울시 강남구","latitude":null,"longitude":null}]}
                """.formatted(propertyId), listBody, JSONCompareMode.STRICT);
        JSONAssert.assertEquals("""
                {"propertyId":%d,"name":"내 건물","address":"서울시 강남구","latitude":null,"longitude":null}
                """.formatted(propertyId), detailBody, JSONCompareMode.STRICT);
    }

    @Test
    void tenantResponsesOnlyAddContractMetadata() throws Exception {
        String expectedTenant = """
                {"tenantId":%d,"propertyId":%d,"roomId":%d,"name":"홍길동",
                 "roomNumber":"101","phone":"010-1234-5678","rentPrice":500000,
                 "maintenanceFee":50000,"depositAmount":10000000,"paymentDay":5,
                 "billingTiming":"PREPAID","rentBillingCycle":"MONTHLY",
                 "startDate":"2026-06-01","endDate":"2027-05-31","notifyEnabled":true,
                 "billingPolicyEffectiveFromMonth":"2026-06","contractType":"ROOM","parkingEnabled":false,"vehicleNumber":null,
                 "dueAlimtalkEnabled":false}
                """.formatted(tenantId, propertyId, roomId);

        JSONAssert.assertEquals("{\"items\":[" + expectedTenant + "]}", bodyOf("/v1/tenants"), JSONCompareMode.STRICT);
        JSONAssert.assertEquals(expectedTenant, bodyOf("/v1/tenants/" + tenantId), JSONCompareMode.STRICT);
    }

    @Test
    void roomResponsesOnlyAddParkingMetadata() throws Exception {
        String expectedRoom = """
                {"roomId":%d,"propertyId":%d,"name":"101","parkingRoom":false,"currentTenant":{
                 "tenantId":%d,"name":"홍길동","startDate":"2026-06-01","endDate":"2027-05-31","contractType":"ROOM"}}
                """.formatted(roomId, propertyId, tenantId);

        JSONAssert.assertEquals(
                "{\"items\":[" + expectedRoom + "]}",
                bodyOf("/v1/properties/" + propertyId + "/rooms"),
                JSONCompareMode.STRICT);
        JSONAssert.assertEquals(expectedRoom, bodyOf("/v1/rooms/" + roomId), JSONCompareMode.STRICT);
    }

    private String bodyOf(String path) throws Exception {
        return mockMvc.perform(get(path).header(HttpHeaders.AUTHORIZATION, bearer))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();
    }
}

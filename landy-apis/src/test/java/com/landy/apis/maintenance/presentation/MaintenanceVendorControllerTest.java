package com.landy.apis.maintenance.presentation;

import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;

import com.landy.usecases.auth.application.AuthUseCase;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;
import com.landy.usecases.maintenance.application.MaintenanceVendorQueryUseCase;
import com.landy.usecases.maintenance.application.dto.MaintenanceMapClusterResponse;
import com.landy.usecases.maintenance.application.dto.MaintenanceMapClusterResponse.Bounds;
import com.landy.usecases.maintenance.application.dto.MaintenanceMapClusterResponse.Marker;
import com.landy.usecases.maintenance.application.dto.MaintenanceMapVendor;
import com.landy.usecases.maintenance.application.dto.MaintenanceMapVendorListResponse;
import com.landy.usecases.maintenance.application.dto.MaintenanceVendorListResponse;
import com.landy.usecases.maintenance.application.dto.MaintenanceVendorResponse;
import com.landy.usecases.maintenance.application.type.ExternalMaintenanceCategory;
import com.landy.usecases.maintenance.application.type.MaintenanceMapMarkerType;
import com.landy.web.auth.presentation.AuthInterceptor;
import com.landy.web.global.config.ExcludedPathPatterns;
import com.landy.web.global.config.WebMvcConfig;
import com.landy.web.global.exception.GlobalExceptionHandler;

@ExtendWith(MockitoExtension.class)
class MaintenanceVendorControllerTest {

    @Mock
    private MaintenanceVendorQueryUseCase maintenanceVendorQueryUseCase;

    @Mock
    private AuthUseCase authUseCase;

    private MockMvc mvc;

    @Test
    void exposesClusterCountsBoundsAndSingletonDetails() throws Exception {
        MaintenanceMapVendor vendor = MaintenanceMapVendor.of(
                42L,
                "개별 업체",
                37.8,
                127.8,
                List.of(ExternalMaintenanceCategory.CLEANING, ExternalMaintenanceCategory.PLUMBING),
                "역삼동");
        given(maintenanceVendorQueryUseCase.findMapClusters(
                        ExternalMaintenanceCategory.CLEANING, 37.0, 127.0, 38.0, 128.0, 12, 300))
                .willReturn(new MaintenanceMapClusterResponse(
                        List.of(
                                new Marker(
                                        MaintenanceMapMarkerType.CLUSTER,
                                        37.5,
                                        127.5,
                                        9,
                                        null,
                                        "grid-v2:12:1:2:CLEANING",
                                        new Bounds(37.49, 127.49, 37.51, 127.51)),
                                new Marker(MaintenanceMapMarkerType.VENDOR, 37.8, 127.8, 1, vendor, null, null)),
                        10,
                        false));
        mvc.perform(get("/v1/maintenance-vendors/map/clusters")
                        .param("swLat", "37")
                        .param("swLng", "127")
                        .param("neLat", "38")
                        .param("neLng", "128")
                        .param("zoom", "12")
                        .param("category", "CLEANING"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalCount").value(10))
                .andExpect(jsonPath("$.truncated").value(false))
                .andExpect(jsonPath("$.items[0].type").value("CLUSTER"))
                .andExpect(jsonPath("$.items[0].count").value(9))
                .andExpect(jsonPath("$.items[0].bounds.neLng").value(127.51))
                .andExpect(jsonPath("$.items[0].clusterId").value("grid-v2:12:1:2:CLEANING"))
                .andExpect(jsonPath("$.items[0].vendor").doesNotExist())
                .andExpect(jsonPath("$.items[1].type").value("VENDOR"))
                .andExpect(jsonPath("$.items[1].vendor.vendorId").value(42))
                .andExpect(jsonPath("$.items[1].vendor.name").value("개별 업체"))
                .andExpect(jsonPath("$.items[1].vendor.categories[0]").value("CLEANING"))
                .andExpect(jsonPath("$.items[1].vendor.categories[1]").value("PLUMBING"))
                .andExpect(jsonPath("$.items[1].vendor.mapCategory").doesNotExist());
    }

    @Test
    void mapReturnsServiceCategoriesAndKeepsItsLimitDefault() throws Exception {
        given(maintenanceVendorQueryUseCase.findMapVendors(null, 37.0, 127.0, 38.0, 128.0, 300))
                .willReturn(MaintenanceMapVendorListResponse.of(
                        List.of(MaintenanceMapVendor.of(
                                42L, "업체", 37.5, 127.5, List.of(ExternalMaintenanceCategory.ELECTRICAL), null)),
                        false));
        mvc.perform(get("/v1/maintenance-vendors/map")
                        .param("swLat", "37")
                        .param("swLng", "127")
                        .param("neLat", "38")
                        .param("neLng", "128"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].vendorId").value(42))
                .andExpect(jsonPath("$.items[0].categories[0]").value("ELECTRICAL"))
                .andExpect(jsonPath("$.items[0].mapCategory").doesNotExist())
                .andExpect(jsonPath("$.items[0].type").doesNotExist())
                .andExpect(jsonPath("$.truncated").value(false));
    }

    @Test
    void missingClusterZoomUsesQueryParameterError() throws Exception {
        given(maintenanceVendorQueryUseCase.findMapClusters(null, 37.0, 127.0, 38.0, 128.0, null, 300))
                .willThrow(BusinessException.of(ErrorCode.QUERY_PARAM_INVALID));
        mvc.perform(get("/v1/maintenance-vendors/map/clusters")
                        .param("swLat", "37")
                        .param("swLng", "127")
                        .param("neLat", "38")
                        .param("neLng", "128"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value("/problems/query-param-invalid"));
    }

    @BeforeEach
    void setup() {
        TestInterceptorRegistry registry = new TestInterceptorRegistry();
        new WebMvcConfig(new AuthInterceptor(authUseCase), new ExcludedPathPatterns(List.of()))
                .addInterceptors(registry);
        mvc = MockMvcBuilders.standaloneSetup(new MaintenanceVendorController(maintenanceVendorQueryUseCase))
                .addInterceptors(registry.registeredInterceptors())
                .setControllerAdvice(new GlobalExceptionHandler(false))
                .build();
    }

    @Test
    void mapEndpointsAcceptElectricalFromTheSharedServiceCategories() throws Exception {
        given(maintenanceVendorQueryUseCase.findMapVendors(
                        ExternalMaintenanceCategory.ELECTRICAL, 37.0, 127.0, 38.0, 128.0, 300))
                .willReturn(MaintenanceMapVendorListResponse.of(List.of(), false));
        given(maintenanceVendorQueryUseCase.findMapClusters(
                        ExternalMaintenanceCategory.ELECTRICAL, 37.0, 127.0, 38.0, 128.0, 12, 300))
                .willReturn(new MaintenanceMapClusterResponse(List.of(), 0, false));
        for (String path : List.of("/map", "/map/clusters")) {
            mvc.perform(get("/v1/maintenance-vendors" + path)
                            .param("swLat", "37")
                            .param("swLng", "127")
                            .param("neLat", "38")
                            .param("neLng", "128")
                            .param("zoom", "12")
                            .param("category", "ELECTRICAL"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.items").isEmpty());
        }
    }

    @Test
    void searchPassesKeywordAndExistingFiltersAndKeepsListResponseShape() throws Exception {
        String keyword = "  랜디%_\\수리  ";
        var vendor = MaintenanceVendorResponse.of(
                42L, "랜디%_\\수리", "서울", 37.5, 127.0, List.of(ExternalMaintenanceCategory.CLEANING), "전국", 1.2);
        given(maintenanceVendorQueryUseCase.findVendors(
                        ExternalMaintenanceCategory.CLEANING, 37.5, 127.0, 2, 10, keyword))
                .willReturn(MaintenanceVendorListResponse.of(List.of(vendor), 2, 10, true));

        mvc.perform(get("/v1/maintenance-vendors")
                        .param("keyword", keyword)
                        .param("category", "CLEANING")
                        .param("latitude", "37.5")
                        .param("longitude", "127.0")
                        .param("page", "2")
                        .param("size", "10"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].vendorId").value(42))
                .andExpect(jsonPath("$.items[0].name").value("랜디%_\\수리"))
                .andExpect(jsonPath("$.items[0].categories[0]").value("CLEANING"))
                .andExpect(jsonPath("$.items[0].distanceKm").value(1.2))
                .andExpect(jsonPath("$.page").value(2))
                .andExpect(jsonPath("$.size").value(10))
                .andExpect(jsonPath("$.hasNext").value(true));
        verify(maintenanceVendorQueryUseCase)
                .findVendors(ExternalMaintenanceCategory.CLEANING, 37.5, 127.0, 2, 10, keyword);
    }

    @Test
    void omittedKeywordPreservesOptionalFiltersAndPaginationDefaults() throws Exception {
        given(maintenanceVendorQueryUseCase.findVendors(null, null, null, 1, 20, null))
                .willReturn(MaintenanceVendorListResponse.of(List.of(), 1, 20, false));

        mvc.perform(get("/v1/maintenance-vendors"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isEmpty())
                .andExpect(jsonPath("$.page").value(1))
                .andExpect(jsonPath("$.size").value(20))
                .andExpect(jsonPath("$.hasNext").value(false));
        verify(maintenanceVendorQueryUseCase).findVendors(null, null, null, 1, 20, null);
    }

    @Test
    void invalidSearchKeywordUsesExistingQueryParameterErrorResponse() throws Exception {
        String keyword = "가".repeat(101);
        given(maintenanceVendorQueryUseCase.findVendors(null, null, null, 1, 20, keyword))
                .willThrow(BusinessException.of(ErrorCode.QUERY_PARAM_INVALID));

        mvc.perform(get("/v1/maintenance-vendors").param("keyword", keyword))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value("/problems/query-param-invalid"));
    }

    private static final class TestInterceptorRegistry extends InterceptorRegistry {

        HandlerInterceptor[] registeredInterceptors() {
            return getInterceptors().toArray(HandlerInterceptor[]::new);
        }
    }
}

package com.landy.admin.contractocr.presentation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.resource.ResourceHttpRequestHandler;

import tools.jackson.databind.json.JsonMapper;

import com.landy.admin.contractocr.presentation.dto.ContractOcrClaimRequest;
import com.landy.contractocr.application.ContractOcrCallbackRouter;

/** 서명 필터를 비켜 간 요청도 callback handler 직전에 필터와 같은 401 problem으로 거절된다. */
class ContractOcrCallbackGuardInterceptorTest {

    private final JsonMapper json = JsonMapper.builder().build();
    private final ContractOcrCallbackGuardInterceptor guard = new ContractOcrCallbackGuardInterceptor(json);

    @Test
    void rejectsCallbackHandlerWithoutFilterVerificationUsingTheFilterProblemBytes() throws Exception {
        var response = new MockHttpServletResponse();

        boolean proceed = guard.preHandle(request(), response, callbackHandler());

        var filterResponse = new MockHttpServletResponse();
        ContractOcrCallbackHmacFilter.writeUnauthorized(filterResponse, json);
        assertThat(proceed).isFalse();
        assertThat(response.getStatus()).isEqualTo(401);
        assertThat(response.getContentType()).isEqualTo(filterResponse.getContentType());
        assertThat(response.getContentAsByteArray()).isEqualTo(filterResponse.getContentAsByteArray());
        var problem = json.readTree(response.getContentAsByteArray());
        assertThat(problem.get("type").asString()).isEqualTo("/problems/contract-ocr-callback-unauthorized");
    }

    @Test
    void passesCallbackHandlerVerifiedByTheFilter() throws Exception {
        var request = request();
        request.setAttribute(ContractOcrCallbackHmacFilter.VERIFIED_ATTRIBUTE, Boolean.TRUE);
        var response = new MockHttpServletResponse();

        assertThat(guard.preHandle(request, response, callbackHandler())).isTrue();
        assertThat(response.getContentAsByteArray()).isEmpty();
    }

    @Test
    void ignoresHandlersOutsideTheCallbackPresentationPackage() throws Exception {
        var response = new MockHttpServletResponse();

        assertThat(guard.preHandle(request(), response, otherHandler())).isTrue();
        assertThat(guard.preHandle(request(), response, new ResourceHttpRequestHandler()))
                .isTrue();
        assertThat(response.getContentAsByteArray()).isEmpty();
    }

    private static MockHttpServletRequest request() {
        return new MockHttpServletRequest("POST", "/internal/v1/contract%2Docr/tasks/x/claim");
    }

    private static HandlerMethod callbackHandler() throws NoSuchMethodException {
        var controller = new ContractOcrTaskController(mock(ContractOcrCallbackRouter.class));
        return new HandlerMethod(
                controller,
                ContractOcrTaskController.class.getMethod("claim", UUID.class, ContractOcrClaimRequest.class));
    }

    private static HandlerMethod otherHandler() throws NoSuchMethodException {
        return new HandlerMethod(new Object(), Object.class.getMethod("toString"));
    }
}

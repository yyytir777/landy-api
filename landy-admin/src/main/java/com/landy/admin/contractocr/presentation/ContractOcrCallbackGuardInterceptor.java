package com.landy.admin.contractocr.presentation;

import java.io.IOException;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.stereotype.Component;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;

import lombok.RequiredArgsConstructor;
import tools.jackson.databind.ObjectMapper;

/**
 * worker callback handler가 {@link ContractOcrCallbackHmacFilter}의 서명 검증을 거친 요청에서만 실행되게 하는 마지막 방어선이다.
 *
 * <p>필터는 경로로 적용 범위를 정하지만 이 검사는 실행될 handler의 패키지로 정한다. 경로 표기나 매핑이 바뀌어 필터를 비켜 간
 * 요청도 callback handler 직전에 필터와 같은 401 problem으로 거절되고, 공통 사용자 인증보다 먼저 실행되어 DB 조회도 하지 않는다.
 */
@Component("adminContractOcrCallbackGuardInterceptor")
@RequiredArgsConstructor
public class ContractOcrCallbackGuardInterceptor implements HandlerInterceptor {

    private static final String CALLBACK_HANDLER_PACKAGE = ContractOcrCallbackGuardInterceptor.class.getPackageName();

    private final ObjectMapper objectMapper;

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler)
            throws IOException {
        if (!(handler instanceof HandlerMethod handlerMethod) || !isCallbackHandler(handlerMethod.getBeanType())) {
            return true;
        }
        if (ContractOcrCallbackHmacFilter.isVerified(request)) {
            return true;
        }
        ContractOcrCallbackHmacFilter.writeUnauthorized(response, objectMapper);
        return false;
    }

    private static boolean isCallbackHandler(Class<?> handlerType) {
        String packageName = handlerType.getPackageName();
        return packageName.equals(CALLBACK_HANDLER_PACKAGE) || packageName.startsWith(CALLBACK_HANDLER_PACKAGE + ".");
    }
}

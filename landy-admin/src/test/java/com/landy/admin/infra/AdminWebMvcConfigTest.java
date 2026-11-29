package com.landy.admin.infra;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.core.MethodParameter;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableHandlerMethodArgumentResolver;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.ServletWebRequest;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;

/** 관리자 인증·인자 해석과 Spring Data Pageable 입력 규칙은 web이 아니라 관리자 설정이 소유한다. */
class AdminWebMvcConfigTest {

    @Test
    void adminPageStartsFromOneAndKeepsResolverDefaults() throws Exception {
        PageableHandlerMethodArgumentResolver resolver = new PageableHandlerMethodArgumentResolver();
        AdminWebMvcConfig.adminPageableCustomizer().customize(resolver);

        Pageable firstPage = resolve(resolver, "page=1&size=5");
        Pageable fallback = resolve(resolver, null);

        assertThat(firstPage.getPageNumber()).isZero();
        assertThat(firstPage.getPageSize()).isEqualTo(5);
        assertThat(fallback.getPageNumber()).isZero();
        assertThat(fallback.getPageSize()).isEqualTo(20);
    }

    private Pageable resolve(PageableHandlerMethodArgumentResolver resolver, String queryString) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/v1/admin/notifications");
        if (queryString != null) {
            for (String pair : queryString.split("&")) {
                String[] nameAndValue = pair.split("=", 2);
                request.addParameter(nameAndValue[0], nameAndValue[1]);
            }
        }
        return resolver.resolveArgument(listMethodParameter(), null, new ServletWebRequest(request), null);
    }

    private MethodParameter listMethodParameter() throws NoSuchMethodException {
        return new MethodParameter(AdminListController.class.getDeclaredMethod("list", Pageable.class), 0);
    }

    private static final class InspectableInterceptorRegistry extends InterceptorRegistry {

        List<Object> interceptors() {
            return getInterceptors();
        }
    }

    private static final class AdminListController {

        @SuppressWarnings("unused")
        private void list(Pageable pageable) {}
    }
}

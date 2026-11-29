package com.landy.admin.global.http;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Objects;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.config.YamlPropertiesFactoryBean;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.mock.web.MockHttpServletRequest;

/** 관리자 소유 경로와 사용자 API가 건너뛰는 경로가 같은 목록이고, MVC와 같은 파싱 경로로 판정되는지 고정한다. */
class AdminHttpPathsTest {

    @Test
    void userApiSkipsExactlyTheAdminOwnedPaths() {
        YamlPropertiesFactoryBean yaml = new YamlPropertiesFactoryBean();
        yaml.setResources(new ClassPathResource("landy-admin.yml"));
        Binder binder = new Binder(new MapConfigurationPropertySource(Objects.requireNonNull(yaml.getObject())));

        List<String> excluded = binder.bind("landy.web.excluded-path-patterns", Bindable.listOf(String.class))
                .orElse(List.of());

        // 목록이 어긋나면 한쪽 경로가 두 인증·두 접근 로그를 거치거나 아무 인증·접근 로그도 거치지 않는다.
        assertThat(excluded).containsExactlyElementsOf(AdminHttpPaths.OWNED);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "/v1/admin",
                "/v1/admin/users",
                "/v1/admin;x/users",
                "/v1/%61dmin/users",
                "/internal/v1/contract-ocr/tasks/1/claim",
                "/internal/v1/contract%2Docr/tasks/1/claim"
            })
    void ownedPathsAreMatchedOnTheDecodedPath(String path) {
        assertThat(AdminHttpPaths.isOwned(new MockHttpServletRequest("GET", path)))
                .isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"/v1/administrators", "/v1/me", "/internal/v1/contract-ocrs/x", "/", "/error"})
    void otherPathsAreNotOwned(String path) {
        assertThat(AdminHttpPaths.isOwned(new MockHttpServletRequest("GET", path)))
                .isFalse();
    }

    @Test
    void onlyTheAdminApiPathRequiresAdminAuthentication() {
        assertThat(AdminHttpPaths.isAdminApi(new MockHttpServletRequest("GET", "/v1/admin/users")))
                .isTrue();
        assertThat(AdminHttpPaths.isAdminApi(new MockHttpServletRequest("GET", "/internal/v1/contract-ocr/tasks/1")))
                .isFalse();
    }
}

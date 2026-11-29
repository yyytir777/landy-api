package com.landy.web.global.config;

import java.util.List;

import jakarta.servlet.http.HttpServletRequest;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.core.env.Environment;
import org.springframework.http.server.PathContainer;
import org.springframework.stereotype.Component;
import org.springframework.web.util.ServletRequestPathUtils;
import org.springframework.web.util.pattern.PathPattern;
import org.springframework.web.util.pattern.PathPatternParser;

/**
 * 같은 서블릿을 쓰는 다른 실행 모듈이 자기 인증·접근 로그로 처리하는 경로다. web의 공통 인증과 접근 로그는 이 경로를 건너뛴다.
 *
 * <p>값은 {@value #PROPERTY} 설정 목록(Spring MVC 경로 패턴)이고 기본은 빈 목록이다. web은 어느 실행 모듈의 경로·타입도 알지
 * 않고, 경로를 소유한 실행 모듈이 자기 설정 파일에 선언한다. 판정은 원시 URI 접두사가 아니라 MVC가 handler를 찾을 때와 같은
 * 파싱 경로(세그먼트 디코딩, {@code ;} 파라미터 제거)로 해서, 표기만 바꾼 요청이 제외 경로를 비켜 가지 못하게 한다.
 */
@Component
public class ExcludedPathPatterns {

    public static final String PROPERTY = "landy.web.excluded-path-patterns";

    private final List<String> patterns;
    private final List<PathPattern> parsedPatterns;

    @Autowired
    public ExcludedPathPatterns(Environment environment) {
        this(Binder.get(environment)
                .bind(PROPERTY, Bindable.listOf(String.class))
                .orElse(List.of()));
    }

    /** 잘못된 패턴은 요청을 받기 전에 기동 실패로 드러나도록 생성할 때 파싱한다. */
    public ExcludedPathPatterns(List<String> patterns) {
        this.patterns = List.copyOf(patterns);
        this.parsedPatterns = this.patterns.stream()
                .map(PathPatternParser.defaultInstance::parse)
                .toList();
    }

    /** 인터셉터 등록에 쓰는 원본 패턴 문자열이다. */
    public List<String> patterns() {
        return patterns;
    }

    /** 요청 경로가 제외 경로에 속하는지 MVC와 같은 파싱 결과로 판정한다. */
    public boolean matches(HttpServletRequest request) {
        if (parsedPatterns.isEmpty()) {
            return false;
        }
        PathContainer path;
        try {
            path = ServletRequestPathUtils.parse(request).pathWithinApplication();
        } catch (IllegalArgumentException malformedPath) {
            // 디코딩할 수 없는 경로는 어느 handler에도 닿지 않는다. 제외하지 않아 web 접근 로그가 그 요청을 남긴다.
            return false;
        }
        return parsedPatterns.stream().anyMatch(pattern -> pattern.matches(path));
    }
}

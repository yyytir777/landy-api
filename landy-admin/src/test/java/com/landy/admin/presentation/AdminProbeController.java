package com.landy.admin.presentation;

import org.springframework.boot.test.context.TestComponent;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import com.landy.admin.global.auth.AdminUserId;

/** 관리자 인가 경계 테스트용 엔드포인트. 운영 관리자 컨트롤러와 같은 패키지에 두어 관리자 예외 처리기가 적용된다. */
@RestController
@TestComponent
public class AdminProbeController {

    @GetMapping("/v1/admin/probe")
    String admin(@AdminUserId Long userId) {
        return userId.toString();
    }
}

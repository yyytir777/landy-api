package com.landy.usecases.bootstrap.application.dto;

/** HTTP 요청 형태와 독립적인 AppBootstrap 업무 입력이다. */
public record AppBootstrapCommand(String platform, String appVersion, Integer buildNumber, String osVersion) {}

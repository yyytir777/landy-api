package com.landy.core.bootstrap.application;

import org.springframework.stereotype.Service;

import lombok.RequiredArgsConstructor;

import com.landy.core.bootstrap.implementation.AppReleasePolicyReader;
import com.landy.usecases.bootstrap.application.AppBootstrapUseCase;
import com.landy.usecases.bootstrap.application.dto.AppBootstrapCommand;
import com.landy.usecases.bootstrap.application.dto.AppBootstrapResponse;

/** 앱 시작 요청에 적용할 배포 정책 조회를 조립한다. */
@Service
@RequiredArgsConstructor
public class AppBootstrapService implements AppBootstrapUseCase {

    private final AppReleasePolicyReader appReleasePolicyReader;

    @Override
    public AppBootstrapResponse bootstrap(AppBootstrapCommand command) {
        return appReleasePolicyReader.bootstrap(command);
    }
}

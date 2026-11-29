package com.landy.usecases.bootstrap.application;

import com.landy.usecases.bootstrap.application.dto.AppBootstrapCommand;
import com.landy.usecases.bootstrap.application.dto.AppBootstrapResponse;

/** 앱 시작 시 클라이언트 버전에 적용할 배포 정책을 조회하는 공개 계약이다. */
public interface AppBootstrapUseCase {

    /**
     * 앱 시작 입력을 배포 정책 조회 작업에 전달해 업데이트 안내 결과를 반환한다.
     */
    AppBootstrapResponse bootstrap(AppBootstrapCommand command);
}

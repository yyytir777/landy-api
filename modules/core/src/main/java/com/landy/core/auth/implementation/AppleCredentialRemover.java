package com.landy.core.auth.implementation;

import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

import com.landy.core.auth.domain.entity.AppleCredential;
import com.landy.core.auth.infra.persistence.AppleCredentialRepository;

/** 외부 토큰 철회가 끝난 credential을 로컬 계정 삭제 트랜잭션 안에서 제거한다. */
@Component
@RequiredArgsConstructor
public class AppleCredentialRemover {

    private final AppleCredentialRepository appleCredentialRepository;

    /**
     * 탈퇴 처리 대상인 Apple 자격 증명을 로컬 트랜잭션에서 물리 삭제한다.
     */
    public void delete(AppleCredential credential) {
        appleCredentialRepository.delete(credential);
    }
}

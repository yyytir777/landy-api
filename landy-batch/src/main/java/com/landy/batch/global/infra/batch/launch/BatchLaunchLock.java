package com.landy.batch.global.infra.batch.launch;

/** 여러 애플리케이션 인스턴스가 같은 Batch JobInstance를 동시에 시작하지 않게 직렬화한다. */
@FunctionalInterface
public interface BatchLaunchLock {

    void execute(long lockKey, Runnable launch);
}

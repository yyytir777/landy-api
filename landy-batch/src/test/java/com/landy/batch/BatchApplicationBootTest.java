package com.landy.batch;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.aop.support.AopUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;

import com.landy.core.fixture.FirebaseTestConfiguration;

/**
 * 배치 실행 진입점의 빈 구성(배치 예약 소유, 공통 업무 트랜잭션 프록시)을 테스트 설정으로 빠르게 확인한다.
 * 운영 classpath에서 HTTP 서버를 열지 않는지는 {@link BatchStandaloneRuntimeTest}가 별도 JVM으로 확인한다.
 */
@SpringBootTest(
        classes = BatchApplication.class,
        properties = {
            "spring.config.import=classpath:landy-runtime.yml,classpath:landy-batch.yml,classpath:landy-test.yml",
            "spring.datasource.url=jdbc:h2:mem:batch-application-boot;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;NON_KEYWORDS=VALUE"
        })
@Import(FirebaseTestConfiguration.class)
class BatchApplicationBootTest {

    @Autowired
    private ApplicationContext context;

    @Test
    void ownsBatchSchedulingWithoutApiOrAdminEntryPoints() {
        assertThat(context.containsBean("batchTriggerScheduler")).isTrue();
        assertThat(context.containsBean("authController")).isFalse();
        assertThat(context.containsBean("adminBatchController")).isFalse();
        assertThat(context.containsBean("contractOcrAnalysisService")).isFalse();
    }

    @Test
    void sharesCoreBusinessBeansWithTransactionProxies() {
        assertThat(context.containsBean("contractAnalysisDataLifecycle")).isTrue();
        assertThat(AopUtils.isAopProxy(context.getBean("authService"))).isTrue();
    }
}

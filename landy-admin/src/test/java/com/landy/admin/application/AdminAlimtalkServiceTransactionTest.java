package com.landy.admin.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.aop.support.AopUtils;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.landy.admin.application.dto.AdminAlimtalkSubmission;
import com.landy.admin.application.dto.AdminSendTestAlimtalkCommand;
import com.landy.admin.application.readmodel.AdminAlimtalkRemoteTemplate;
import com.landy.admin.domain.entity.AdminAlimtalkTemplate;
import com.landy.admin.domain.type.AdminAlimtalkStatus;
import com.landy.admin.domain.type.AdminAlimtalkType;
import com.landy.admin.fixture.AdminAlimtalkTemplateFixture;
import com.landy.admin.global.config.AdminClockConfig;
import com.landy.admin.implementation.AdminUsageSettlement;
import com.landy.admin.infra.persistence.AdminAlimtalkOutboxRepository;
import com.landy.admin.infra.persistence.AdminAlimtalkQueryRepository;
import com.landy.admin.infra.persistence.AdminAlimtalkTemplateRepository;
import com.landy.admin.infra.solapi.AdminSolapiAlimtalkSender;
import com.landy.admin.infra.solapi.AdminSolapiTemplateClient;

/** 실제 Spring 트랜잭션 프록시와 JDBC 트랜잭션 매니저로 외부 왕복의 커넥션 점유를 검증한다. */
class AdminAlimtalkServiceTransactionTest {

    private final AdminAlimtalkTemplateRepository templates = mock(AdminAlimtalkTemplateRepository.class);
    private final AdminSolapiTemplateClient templateClient = mock(AdminSolapiTemplateClient.class);
    private final AdminSolapiAlimtalkSender gateway = mock(AdminSolapiAlimtalkSender.class);
    private final AdminUsageSettlement adminUsageSettlement = mock(AdminUsageSettlement.class);
    private final DriverManagerDataSource dataSource =
            new DriverManagerDataSource("jdbc:h2:mem:admin-alimtalk-transaction", "sa", "");
    private final AdminAlimtalkTemplate template = AdminAlimtalkTemplateFixture.template(
            AdminAlimtalkType.OVERDUE, "pf-test", "template-test", "#{납부액}원", true);

    private AnnotationConfigApplicationContext context;
    private AdminAlimtalkService service;

    @BeforeEach
    void setUp() {
        context = new AnnotationConfigApplicationContext();
        context.register(TransactionConfiguration.class);
        context.registerBean(PlatformTransactionManager.class, () -> new JdbcTransactionManager(dataSource));
        context.registerBean(AdminAlimtalkTemplateRepository.class, () -> templates);
        context.registerBean(AdminAlimtalkQueryRepository.class, () -> mock(AdminAlimtalkQueryRepository.class));
        context.registerBean(AdminAlimtalkOutboxRepository.class, () -> mock(AdminAlimtalkOutboxRepository.class));
        context.registerBean(AdminClockConfig.ADMIN_CLOCK, Clock.class, Clock::systemDefaultZone);
        context.registerBean(AdminSolapiTemplateClient.class, () -> templateClient);
        context.registerBean(AdminSolapiAlimtalkSender.class, () -> gateway);
        context.registerBean(AdminAlimtalkService.class);
        // 이 테스트는 원격 조회·운영 테스트 발송의 트랜잭션 경계를 검증하며 사용자 발송 정산을 실행하지 않는다.
        context.registerBean(AdminUsageSettlement.class, () -> adminUsageSettlement);
        context.registerBean(com.landy.admin.implementation.AdminAlimtalkRemoteTemplateReader.class);
        context.registerBean(com.landy.admin.implementation.AdminAlimtalkTestSender.class);
        context.registerBean(com.landy.admin.implementation.AdminAlimtalkResolutionManager.class);
        context.registerBean(com.landy.admin.implementation.AdminAlimtalkReader.class);
        context.registerBean(
                tools.jackson.databind.ObjectMapper.class,
                () -> tools.jackson.databind.json.JsonMapper.builder().build());
        context.registerBean(com.landy.admin.implementation.AdminAlimtalkSnapshotCodec.class);
        context.registerBean(com.landy.admin.implementation.AdminAlimtalkTemplateManager.class);
        context.registerBean(com.landy.admin.implementation.AdminAlimtalkTemplateWriter.class);
        context.refresh();
        service = context.getBean(AdminAlimtalkService.class);
        assertThat(AopUtils.isAopProxy(service)).isTrue();

        given(templates.findByTypeAndDeletedAtIsNull(AdminAlimtalkType.OVERDUE)).willReturn(Optional.of(template));
        given(gateway.isConfigured()).willReturn(true);
        given(templateClient.findRemoteTemplate("template-test")).willAnswer(invocation -> {
            assertOutsideTransaction();
            return Optional.of(new AdminAlimtalkRemoteTemplate(
                    "template-test",
                    "미납 안내",
                    "#{납부액}원",
                    List.of("#{납부액}"),
                    "APPROVED",
                    "NONE",
                    null,
                    null,
                    "pf-test",
                    "BA",
                    null,
                    null,
                    List.of(),
                    List.of(),
                    null));
        });
    }

    @AfterEach
    void tearDown() {
        context.close();
    }

    @Test
    @DisplayName("승인 템플릿 원격 조회는 DB 트랜잭션을 유지하지 않는다")
    void looksUpRemoteTemplateOutsideTransaction() {
        assertThat(service.getRemoteTemplate(AdminAlimtalkType.OVERDUE)).isNotNull();
    }

    @Test
    @DisplayName("명시 동기화의 공급자 조회는 DB 트랜잭션 밖에서 수행한다")
    void synchronizesTemplateOutsideTransaction() {
        assertThat(service.syncTemplate(AdminAlimtalkType.OVERDUE).syncRequired())
                .isFalse();
    }

    @Test
    @DisplayName("테스트 발송은 승인 저장본을 사용하고 제출은 DB 트랜잭션 밖에서 수행한다")
    void sendsTestOutsideTransaction() {
        given(gateway.submit(any(), any())).willAnswer(invocation -> {
            assertOutsideTransaction();
            return new AdminAlimtalkSubmission(AdminAlimtalkStatus.SENT, "message-test", "2000");
        });

        assertThat(service.sendTest(new AdminSendTestAlimtalkCommand(
                                AdminAlimtalkType.OVERDUE, "01012345678", Map.of("#{납부액}", "500,000")))
                        .status())
                .isEqualTo(AdminAlimtalkStatus.SENT);
        verifyNoInteractions(adminUsageSettlement);
    }

    @Test
    @DisplayName("DB 설정 목록 조회는 읽기 전용 트랜잭션을 유지한다")
    void keepsDatabaseReadTransaction() {
        given(templates.findAllByDeletedAtIsNullOrderByTypeAsc()).willAnswer(invocation -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                    .isTrue();
            assertThat(TransactionSynchronizationManager.isCurrentTransactionReadOnly())
                    .isTrue();
            return List.of(template);
        });

        assertThat(service.getTemplates().templates()).hasSize(1);
    }

    private void assertOutsideTransaction() {
        assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                .isFalse();
        assertThat(TransactionSynchronizationManager.hasResource(dataSource)).isFalse();
    }

    @Configuration(proxyBeanMethods = false)
    @EnableTransactionManagement
    static class TransactionConfiguration {}
}

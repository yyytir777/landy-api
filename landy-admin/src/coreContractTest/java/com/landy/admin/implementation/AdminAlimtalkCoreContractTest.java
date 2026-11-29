package com.landy.admin.implementation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import com.landy.admin.AdminCoreContractApplication;
import com.landy.admin.application.AdminAlimtalkService;
import com.landy.admin.application.dto.AdminAlimtalkSummary;
import com.landy.admin.application.dto.AdminResolveAlimtalkCommand;
import com.landy.admin.application.dto.AdminUpdateAlimtalkTemplateCommand;
import com.landy.admin.application.readmodel.AdminAlimtalkRemoteTemplate;
import com.landy.admin.domain.type.AdminAlimtalkStatus;
import com.landy.admin.domain.type.AdminAlimtalkType;
import com.landy.admin.global.exception.AdminErrorCode;
import com.landy.admin.global.exception.AdminException;
import com.landy.admin.infra.solapi.AdminSolapiTemplateClient;
import com.landy.core.fixture.FirebaseTestConfiguration;
import com.landy.core.rental.alimtalk.AlimtalkTemplateFixture;
import com.landy.core.rental.alimtalk.application.send.AlimtalkSubmission;
import com.landy.core.rental.alimtalk.domain.entity.Alimtalk;
import com.landy.core.rental.alimtalk.domain.entity.AlimtalkOutboxEvent;
import com.landy.core.rental.alimtalk.domain.type.AlimtalkStatus;
import com.landy.core.rental.alimtalk.domain.type.AlimtalkTrigger;
import com.landy.core.rental.alimtalk.domain.type.AlimtalkType;
import com.landy.core.rental.alimtalk.implementation.AlimtalkRecorder;
import com.landy.core.rental.alimtalk.implementation.message.AlimtalkTemplateProvider;
import com.landy.core.rental.alimtalk.infra.persistence.AlimtalkTemplateRepository;
import com.landy.core.user.domain.entity.User;
import com.landy.core.user.domain.type.OAuthProvider;
import com.landy.core.user.domain.type.UserStatus;
import com.landy.core.user.infra.persistence.UserRepository;

/**
 * 관리자 알림톡 설정 변경과 수동 종결이 사용자 경로·배치의 발송과 같은 행·같은 조건을 지키는지 대조한다.
 *
 * <p>발송 경로는 관리자가 바꾼 템플릿을 캐시 없이 매번 읽고, 공급자 결과 기록과 관리자 종결은 같은 시도를 상태 조건으로 서로
 * 배제한다. 관리자 쪽 판정·조건이 사용자 경로와 갈라지면 화면이 거짓 상태를 보이거나 이중 과금·거짓 실패가 생긴다.
 */
@SpringBootTest(classes = AdminCoreContractApplication.class)
@Import(FirebaseTestConfiguration.class)
class AdminAlimtalkCoreContractTest {

    @Autowired
    private AdminAlimtalkService adminAlimtalkService;

    @Autowired
    private AlimtalkTemplateRepository alimtalkTemplateRepository;

    @Autowired
    private AlimtalkTemplateProvider alimtalkTemplateProvider;

    @Autowired
    private AlimtalkRecorder alimtalkRecorder;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private UserRepository userRepository;

    @MockitoBean
    private AdminSolapiTemplateClient templateClient;

    private final List<Long> userIds = new ArrayList<>();

    @BeforeEach
    void seedTemplates() {
        AlimtalkTemplateFixture.seedSendable(alimtalkTemplateRepository);
    }

    @AfterEach
    void deleteRows() {
        for (Long userId : userIds) {
            jdbcTemplate.update(
                    "delete from alimtalk_outbox where alimtalk_id in (select alimtalk_id from alimtalks where user_id = ?)",
                    userId);
            jdbcTemplate.update("delete from alimtalks where user_id = ?", userId);
            jdbcTemplate.update("delete from usage_reservations where user_id = ?", userId);
            jdbcTemplate.update("delete from usage_allowances where user_id = ?", userId);
            userRepository.deleteById(userId);
        }
    }

    @Test
    void userPathSendReadsAdminTemplateChangesWithoutRestart() {
        given(templateClient.findRemoteTemplate("due-template"))
                .willReturn(Optional.of(new AdminAlimtalkRemoteTemplate(
                        "due-template",
                        "납부 안내",
                        "#{세대정보} 새 문구 #{납부액}원",
                        List.of(),
                        "APPROVED",
                        "TEXT",
                        "#{세입자명}님 납부 안내",
                        "납부 알림",
                        "pf-new",
                        "BA",
                        "안내 사본",
                        null,
                        List.of(Map.of("buttonType", "WL", "buttonName", "확인", "linkMo", "https://fixture.invalid")),
                        List.of(),
                        null)));
        adminAlimtalkService.updateTemplate(
                AdminAlimtalkType.DUE, new AdminUpdateAlimtalkTemplateCommand("pf-new", null, null, null));
        assertThat(alimtalkTemplateProvider.findSendable(AlimtalkType.DUE))
                .get()
                .satisfies(template -> {
                    assertThat(template.pfId()).isEqualTo("pf-new");
                    assertThat(template.templateId()).isEqualTo("due-template");
                    assertThat(template.body()).isEqualTo("#{세대정보} 새 문구 #{납부액}원");
                    assertThat(template.title()).isEqualTo("#{세입자명}님 납부 안내");
                    assertThat(template.snapshot().extra()).isEqualTo("안내 사본");
                    assertThat(template.snapshot().buttons())
                            .containsExactly(Map.of(
                                    "buttonType", "WL", "buttonName", "확인", "linkMo", "https://fixture.invalid"));
                });
        adminAlimtalkService.updateTemplate(
                AdminAlimtalkType.OVERDUE, new AdminUpdateAlimtalkTemplateCommand(null, null, null, false));
        assertThat(alimtalkTemplateProvider.findSendable(AlimtalkType.OVERDUE)).isEmpty();
        assertThat(adminAlimtalkService.getTemplates().templates())
                .filteredOn(template -> template.type() == AdminAlimtalkType.OVERDUE)
                .singleElement()
                .satisfies(template -> assertThat(template.sendable()).isFalse());
    }

    @Test
    void directDatabaseIdentityEditInvalidatesTheSnapshotForBothModules() {
        jdbcTemplate.update("update alimtalk_templates set pf_id='direct-change' where type='DUE'");
        assertThat(alimtalkTemplateProvider.findSendable(AlimtalkType.DUE)).isEmpty();
        assertThat(adminAlimtalkService.getTemplates().templates())
                .filteredOn(template -> template.type() == AdminAlimtalkType.DUE)
                .singleElement()
                .satisfies(template -> {
                    assertThat(template.sendable()).isFalse();
                    assertThat(template.syncRequired()).isTrue();
                });
    }

    @Test
    void adminClosesAPendingAttemptAndALateProviderResultDoesNotOverwriteIt() {
        AlimtalkOutboxEvent attempt = userPathRequest(AlimtalkType.DUE, AlimtalkTrigger.SCHEDULED);
        assertThat(alimtalkRecorder.markSubmitted(attempt.getAlimtalkOutboxEventId(), YearMonth.of(2026, 9), 700_000L))
                .isTrue();

        AdminAlimtalkSummary resolved = adminAlimtalkService.resolveUnfinished(
                attempt.getAlimtalkId(), new AdminResolveAlimtalkCommand(AdminAlimtalkStatus.SENT, "M-console-1"));
        // 늦게 돌아온 공급자 결과는 PENDING 한정 조건이라 운영자의 종결을 덮지 않는다.
        alimtalkRecorder.finish(
                attempt.getAlimtalkOutboxEventId(), new AlimtalkSubmission(AlimtalkStatus.FAILED, null, "3059"));

        assertThat(resolved.status()).isEqualTo(AdminAlimtalkStatus.SENT);
        assertThat(attemptRow(attempt.getAlimtalkOutboxEventId()))
                .containsEntry("status", "SENT")
                .containsEntry("message_id", "M-console-1")
                .containsEntry("provider_code", "MANUAL");
        assertThat(remainingAlimtalk(userIds.getLast())).isEqualTo(29);
    }

    @Test
    void adminDiscardOfAReadyAttemptStopsTheUserPathFromSubmittingIt() {
        AlimtalkOutboxEvent attempt = userPathRequest(AlimtalkType.OVERDUE, AlimtalkTrigger.MANUAL);

        adminAlimtalkService.resolveUnfinished(
                attempt.getAlimtalkId(), new AdminResolveAlimtalkCommand(AdminAlimtalkStatus.FAILED, null));

        assertThat(alimtalkRecorder.markSubmitted(attempt.getAlimtalkOutboxEventId(), YearMonth.of(2026, 9), 700_000L))
                .isFalse();
        assertThat(attemptRow(attempt.getAlimtalkOutboxEventId()))
                .containsEntry("status", "FAILED")
                .containsEntry("provider_code", "MANUAL")
                .containsEntry("submitted_at", null);
        assertThat(remainingAlimtalk(userIds.getLast())).isEqualTo(30);
    }

    @Test
    void adminCannotCloseAnAttemptTheUserPathAlreadyClaimedAsFailedOnly() {
        AlimtalkOutboxEvent attempt = userPathRequest(AlimtalkType.DUE, AlimtalkTrigger.SCHEDULED);
        alimtalkRecorder.markSubmitted(attempt.getAlimtalkOutboxEventId(), YearMonth.of(2026, 9), 700_000L);
        alimtalkRecorder.finish(
                attempt.getAlimtalkOutboxEventId(), new AlimtalkSubmission(AlimtalkStatus.SENT, "m-1", "2000"));

        assertThatThrownBy(() -> adminAlimtalkService.resolveUnfinished(
                        attempt.getAlimtalkId(), new AdminResolveAlimtalkCommand(AdminAlimtalkStatus.FAILED, null)))
                .isInstanceOfSatisfying(
                        AdminException.class,
                        exception ->
                                assertThat(exception.getErrorCode()).isEqualTo(AdminErrorCode.ALIMTALK_NOT_PENDING));
        assertThat(attemptRow(attempt.getAlimtalkOutboxEventId()))
                .containsEntry("status", "SENT")
                .containsEntry("provider_code", "2000");
    }

    @Test
    void adminHistoryShowsUserPathRowsWithTheirLatestAttempt() {
        AlimtalkOutboxEvent attempt = userPathRequest(AlimtalkType.DUE, AlimtalkTrigger.SCHEDULED);
        alimtalkRecorder.markSubmitted(attempt.getAlimtalkOutboxEventId(), YearMonth.of(2026, 8), 650_000L);
        alimtalkRecorder.finish(
                attempt.getAlimtalkOutboxEventId(), new AlimtalkSubmission(AlimtalkStatus.SENT, "m-1", "2000"));
        Long userId = userIds.getLast();

        List<AdminAlimtalkSummary> history = adminAlimtalkService
                .getAlimtalks(
                        userId,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        PageRequest.of(0, 20, Sort.by(Sort.Direction.DESC, "createdAt")))
                .alimtalks();

        assertThat(history).singleElement().satisfies(summary -> {
            assertThat(summary.alimtalkId()).isEqualTo(attempt.getAlimtalkId());
            assertThat(summary.type()).isEqualTo(AdminAlimtalkType.DUE);
            assertThat(summary.status()).isEqualTo(AdminAlimtalkStatus.SENT);
            // 제출할 때 다시 계산한 회차·금액이 이력에 남는다.
            assertThat(summary.billingMonth()).isEqualTo("2026-08");
            assertThat(summary.amount()).isEqualTo(650_000L);
            assertThat(summary.messageId()).isEqualTo("m-1");
            assertThat(summary.providerCode()).isEqualTo("2000");
        });
    }

    /** 사용자 경로·배치가 발송을 요청해 이력과 첫 시도(READY)를 함께 남긴 상태다. */
    private AlimtalkOutboxEvent userPathRequest(AlimtalkType type, AlimtalkTrigger trigger) {
        User user = userRepository.saveAndFlush(User.builder()
                .email("alimtalk-contract-" + UUID.randomUUID() + "@example.com")
                .provider(OAuthProvider.GOOGLE)
                .userStatus(UserStatus.VERIFIED)
                .build());
        Long userId = user.getUserId();
        userIds.add(userId);
        jdbcTemplate.update(
                "INSERT INTO usage_allowances (user_id, alimtalk_free_limit, alimtalk_remaining, alimtalk_reserved, contract_remaining, contract_reserved, created_at, updated_at) VALUES (?, 30, 30, 0, 5, 0, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)",
                userId);
        return alimtalkRecorder.recordRequest(Alimtalk.toTenant(
                userId, userId + 1, type, trigger, YearMonth.of(2026, 9), LocalDate.of(2026, 9, 20), 700_000L));
    }

    /** 두 모듈의 실제 정산 뒤 무료 횟수가 한 번만 소비·환원됐는지 DB에서 확인한다. */
    private int remainingAlimtalk(Long userId) {
        return jdbcTemplate.queryForObject(
                "select alimtalk_remaining from usage_allowances where user_id = ?", Integer.class, userId);
    }

    private Map<String, Object> attemptRow(Long attemptId) {
        return jdbcTemplate.queryForMap("""
                select status, message_id, provider_code, submitted_at
                from alimtalk_outbox where alimtalk_outbox_event_id = ?
                """, attemptId);
    }
}

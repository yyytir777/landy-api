package com.landy.admin.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import com.landy.admin.AdminApplication;
import com.landy.admin.application.dto.AdminFcmTokenTestSendCommand;
import com.landy.admin.application.dto.AdminUpdateSilentWakeupSubscriptionCommand;
import com.landy.admin.domain.entity.AdminFcmToken;
import com.landy.admin.domain.type.AdminPlatform;
import com.landy.admin.fixture.AdminFirebaseTestConfiguration;
import com.landy.admin.fixture.AdminNotifyRows;
import com.landy.admin.fixture.AdminUserRows;
import com.landy.admin.global.exception.AdminErrorCode;
import com.landy.admin.global.exception.AdminException;
import com.landy.admin.implementation.AdminSilentWakeupSubscriptions;
import com.landy.admin.infra.fcm.AdminFcmClient;
import com.landy.admin.infra.persistence.AdminFcmTokenQueryRepository;

/**
 * 관리자 FCM 조작의 DB 기록이 외부 FCM 호출과 별도로 커밋되는지 실제 트랜잭션 프록시로 확인한다.
 *
 * <p>테스트 트랜잭션으로 감싸면 실패한 호출 뒤에도 같은 트랜잭션 안에서 행이 보이므로 커밋 여부를 판별할 수 없다.
 * 그래서 이 테스트만 트랜잭션 없이 실행하고 만든 행을 직접 지운다.
 */
@SpringBootTest(classes = AdminApplication.class)
@Import(AdminFirebaseTestConfiguration.class)
class AdminFcmTokenCommitBoundaryTest {

    @Autowired
    private AdminFcmTokenService adminFcmTokenService;

    @Autowired
    private AdminFcmTokenQueryRepository adminFcmTokenQueryRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @MockitoBean
    private AdminSilentWakeupSubscriptions subscriptions;

    @MockitoBean
    private AdminFcmClient adminFcmClient;

    private Long userId;
    private Long fcmTokenId;
    private String fcmTokenValue;

    @BeforeEach
    void saveAndroidToken() {
        // 토큰 조작은 활성 소유자도 검증하므로 실제 활성 계정과 등록 토큰을 함께 준비한다.
        userId = AdminUserRows.insertUser(jdbcTemplate, "KAKAO", "ONBOARDED");
        fcmTokenValue = UUID.randomUUID().toString();
        fcmTokenId = AdminNotifyRows.insertFcmToken(jdbcTemplate, userId, fcmTokenValue, AdminPlatform.ANDROID);
    }

    @AfterEach
    void deleteCommittedRows() {
        jdbcTemplate.update("delete from notifications where user_id = ?", userId);
        jdbcTemplate.update("delete from fcm_tokens where fcm_token_id = ?", fcmTokenId);
        jdbcTemplate.update("delete from users where user_id = ?", userId);
    }

    @Test
    void 테스트_푸시_발송이_실패해도_먼저_커밋한_CUSTOM_알림은_남는다() {
        given(adminFcmClient.sendToToken(fcmTokenValue, "실패 제목", "실패 본문"))
                .willThrow(AdminException.of(AdminErrorCode.FCM_FAILED));

        assertThatThrownBy(() -> adminFcmTokenService.sendTestMessage(
                        fcmTokenId, new AdminFcmTokenTestSendCommand("실패 제목", "실패 본문")))
                .isInstanceOf(AdminException.class);

        List<Map<String, Object>> committedNotifications =
                jdbcTemplate.queryForList("select title, content, type from notifications where user_id = ?", userId);
        assertThat(committedNotifications)
                .singleElement()
                .satisfies(notification -> assertThat(notification)
                        .containsEntry("title", "실패 제목")
                        .containsEntry("content", "실패 본문")
                        .containsEntry("type", "CUSTOM"));
    }

    @Test
    void 토픽_구독_변경이_실패하면_구독_표시를_커밋하지_않는다() {
        given(subscriptions.subscribe(fcmTokenValue)).willReturn(false);

        assertThatThrownBy(() -> adminFcmTokenService.updateSilentWakeupSubscription(
                        fcmTokenId, new AdminUpdateSilentWakeupSubscriptionCommand(true)))
                .isInstanceOf(AdminException.class)
                .extracting("errorCode")
                .isEqualTo(AdminErrorCode.FCM_TOPIC_SUBSCRIPTION_FAILED);

        assertThat(committedToken().getSilentWakeupSubscribed()).isFalse();
    }

    @Test
    void 토픽_구독_변경이_성공하면_구독_표시를_커밋한다() {
        given(subscriptions.subscribe(fcmTokenValue)).willReturn(true);

        adminFcmTokenService.updateSilentWakeupSubscription(
                fcmTokenId, new AdminUpdateSilentWakeupSubscriptionCommand(true));

        assertThat(committedToken().getSilentWakeupSubscribed()).isTrue();
    }

    @Test
    void 토큰_비활성화가_커밋된_뒤에_silent_wakeup_구독을_해제한다() {
        given(subscriptions.unsubscribe(fcmTokenValue)).willReturn(true);

        adminFcmTokenService.deactivateFcmToken(fcmTokenId);

        assertThat(adminFcmTokenQueryRepository.findByFcmTokenIdAndDeletedAtIsNull(fcmTokenId))
                .isEmpty();
        verify(subscriptions, timeout(5_000)).unsubscribe(fcmTokenValue);
    }

    /** 서비스 호출과 별도인 새 조회로 커밋된 관리자 매핑 값을 읽는다. */
    private AdminFcmToken committedToken() {
        return adminFcmTokenQueryRepository
                .findByFcmTokenIdAndDeletedAtIsNull(fcmTokenId)
                .orElseThrow();
    }
}

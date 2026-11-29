package com.landy.apis.presentation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.landy.apis.auth.presentation.AuthController;
import com.landy.apis.bootstrap.presentation.AppBootstrapController;
import com.landy.apis.feedback.presentation.FeedbackController;
import com.landy.apis.notification.presentation.NotificationController;
import com.landy.apis.sms.presentation.SmsHistoryController;
import com.landy.apis.sms.presentation.SmsTemplateController;
import com.landy.apis.user.presentation.UserController;
import com.landy.usecases.auth.application.AuthUseCase;
import com.landy.usecases.auth.application.dto.ConfirmPhoneVerificationCommand;
import com.landy.usecases.auth.application.dto.LoginCommand;
import com.landy.usecases.auth.application.dto.PhoneVerificationCommand;
import com.landy.usecases.auth.application.dto.RefreshCommand;
import com.landy.usecases.bootstrap.application.AppBootstrapUseCase;
import com.landy.usecases.bootstrap.application.dto.AppBootstrapCommand;
import com.landy.usecases.feedback.application.FeedbackUseCase;
import com.landy.usecases.feedback.application.dto.FeedbackIntentCommand;
import com.landy.usecases.notification.application.NotificationUseCase;
import com.landy.usecases.notification.application.device.FcmTokenUseCase;
import com.landy.usecases.notification.application.dto.ReadNotificationsCommand;
import com.landy.usecases.notification.application.dto.RegisterFcmTokenCommand;
import com.landy.usecases.notification.application.type.ExternalPlatform;
import com.landy.usecases.sms.application.SmsHistoryUseCase;
import com.landy.usecases.sms.application.SmsTemplateUseCase;
import com.landy.usecases.sms.application.dto.CreateSmsHistoryCommand;
import com.landy.usecases.sms.application.dto.CreateSmsTemplateCommand;
import com.landy.usecases.sms.application.dto.UpdateSmsTemplateCommand;
import com.landy.usecases.user.application.UserUseCase;
import com.landy.usecases.user.application.dto.UpdateNotificationSettingsCommand;
import com.landy.usecases.user.application.type.ExternalOAuthProvider;
import com.landy.web.auth.presentation.AuthArgumentResolver;
import com.landy.web.auth.presentation.AuthInterceptor;
import com.landy.web.global.exception.GlobalExceptionHandler;

/** 실제 JSON 바인딩과 검증 이후 Command만 application에 전달되는 경계를 검증한다. */
class ApiRequestCommandBoundaryTest {

    private final AuthUseCase authUseCase = mock(AuthUseCase.class);
    private final AppBootstrapUseCase appBootstrapUseCase = mock(AppBootstrapUseCase.class);
    private final FeedbackUseCase feedbackUseCase = mock(FeedbackUseCase.class);
    private final UserUseCase userUseCase = mock(UserUseCase.class);
    private final FcmTokenUseCase fcmTokenUseCase = mock(FcmTokenUseCase.class);
    private final NotificationUseCase notificationUseCase = mock(NotificationUseCase.class);
    private final SmsHistoryUseCase smsHistoryUseCase = mock(SmsHistoryUseCase.class);
    private final SmsTemplateUseCase smsTemplateUseCase = mock(SmsTemplateUseCase.class);
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.standaloneSetup(
                        new AuthController(authUseCase),
                        new AppBootstrapController(appBootstrapUseCase),
                        new FeedbackController(feedbackUseCase),
                        new UserController(userUseCase, fcmTokenUseCase),
                        new NotificationController(notificationUseCase),
                        new SmsHistoryController(smsHistoryUseCase),
                        new SmsTemplateController(smsTemplateUseCase))
                .setCustomArgumentResolvers(new AuthArgumentResolver())
                .setControllerAdvice(new GlobalExceptionHandler(false))
                .build();
    }

    @Test
    void 인증_요청은_외부_필드와_선택_인증코드를_보존한_Command로_전달한다() throws Exception {
        mvc.perform(json(post("/v1/auth/login"), """
                {"provider":"APPLE","token":"identity-token"}
                """)).andExpect(status().isOk());
        mvc.perform(json(post("/v1/auth/phone-verifications"), """
                {"provider":"APPLE","token":"identity-token","phone":"010-1234-5678","authorizationCode":"apple-code"}
                """)).andExpect(status().isOk());
        mvc.perform(json(post("/v1/auth/phone-verifications/confirm"), """
                {"code":"123456"}
                """)).andExpect(status().isOk());
        mvc.perform(json(post("/v1/auth/refresh"), """
                {"refreshToken":"refresh-token"}
                """)).andExpect(status().isOk());
        verify(authUseCase).login(new LoginCommand(ExternalOAuthProvider.APPLE, "identity-token"));
        verify(authUseCase)
                .sendPhoneVerification(new PhoneVerificationCommand(
                        ExternalOAuthProvider.APPLE, "identity-token", "010-1234-5678", "apple-code"));
        verify(authUseCase).confirmPhoneVerification(7L, new ConfirmPhoneVerificationCommand("123456"));
        verify(authUseCase).refresh(new RefreshCommand("refresh-token"));
    }

    @Test
    void 이전_전화인증_요청의_생략된_authorizationCode는_null로_유지한다() throws Exception {
        mvc.perform(json(post("/v1/auth/phone-verifications"), """
                {"provider":"GOOGLE","token":"id-token","phone":"010-1234-5678"}
                """)).andExpect(status().isOk());
        verify(authUseCase)
                .sendPhoneVerification(
                        new PhoneVerificationCommand(ExternalOAuthProvider.GOOGLE, "id-token", "010-1234-5678", null));
    }

    @Test
    void 요청_검증에_실패하면_Command를_서비스에_전달하지_않는다() throws Exception {
        mvc.perform(json(post("/v1/auth/login"), """
                {"provider":"GOOGLE","token":" "}
                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value("/problems/request-body-invalid"));
        mvc.perform(json(post("/v1/auth/phone-verifications/confirm"), """
                {"code":"12345"}
                """)).andExpect(status().isBadRequest());
        mvc.perform(json(post("/v1/me/fcm-tokens"), """
                {"token":"token"}
                """)).andExpect(status().isBadRequest());
        verifyNoInteractions(authUseCase, fcmTokenUseCase);
    }

    @Test
    void bootstrap_POST와_필수_buildNumber_검증을_유지한다() throws Exception {
        mvc.perform(json(post("/app/bootstrap"), """
                {"platform":"android","buildNumber":42}
                """)).andExpect(status().isOk());
        verify(appBootstrapUseCase).bootstrap(new AppBootstrapCommand("android", null, 42, null));
        mvc.perform(json(post("/app/bootstrap"), """
                {"platform":"android"}
                """)).andExpect(status().isBadRequest());
        verify(appBootstrapUseCase, times(1)).bootstrap(new AppBootstrapCommand("android", null, 42, null));
    }

    @Test
    void 알림_일괄읽음은_본문생략_null_빈목록의_서로다른_의미를_유지한다() throws Exception {
        mvc.perform(patch("/v1/notifications/read").requestAttr(AuthInterceptor.USER_ID, 7L))
                .andExpect(status().isNoContent());
        mvc.perform(json(patch("/v1/notifications/read"), "{}")).andExpect(status().isNoContent());
        mvc.perform(json(patch("/v1/notifications/read"), "{\"notificationIds\":[]}"))
                .andExpect(status().isNoContent());
        mvc.perform(json(patch("/v1/notifications/read"), "{\"notificationIds\":[8,9]}"))
                .andExpect(status().isNoContent());
        ArgumentCaptor<ReadNotificationsCommand> command = ArgumentCaptor.forClass(ReadNotificationsCommand.class);
        verify(notificationUseCase, times(4)).markNotificationsAsRead(eq(7L), command.capture());
        assertThat(command.getAllValues())
                .containsExactly(
                        ReadNotificationsCommand.all(),
                        ReadNotificationsCommand.all(),
                        new ReadNotificationsCommand(List.of()),
                        new ReadNotificationsCommand(List.of(8L, 9L)));
    }

    @Test
    void 알림_읽음의_잘못된_ID는_기존처럼_400이다() throws Exception {
        mvc.perform(json(patch("/v1/notifications/read"), "{\"notificationIds\":[null]}"))
                .andExpect(status().isBadRequest());
        mvc.perform(json(patch("/v1/notifications/read"), "{\"notificationIds\":[0]}"))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(notificationUseCase);
    }

    @Test
    void 사용자_부분수정은_null을_유지하고_인증된_사용자_ID를_별도로_전달한다() throws Exception {
        mvc.perform(json(patch("/v1/me/notification"), "{\"notifyOverdue\":false}"))
                .andExpect(status().isOk());
        verify(userUseCase)
                .updateNotificationSettings(7L, new UpdateNotificationSettingsCommand(null, false, null, null, null));
        mvc.perform(json(post("/v1/me/fcm-tokens"), "{\"token\":\"device-token\",\"platform\":\"ANDROID\"}"))
                .andExpect(status().isNoContent());
        verify(fcmTokenUseCase)
                .registerFcmToken(7L, new RegisterFcmTokenCommand("device-token", ExternalPlatform.ANDROID));
    }

    @Test
    void SMS_수신자_중첩DTO를_변환해도_순서와_중복과_누락템플릿을_보존한다() throws Exception {
        mvc.perform(json(post("/v1/sms-histories"), """
                {"title":"안내","body":"납부 안내","recipients":[{"tenantId":9},{"tenantId":8},{"tenantId":9}]}
                """)).andExpect(status().isCreated());
        verify(smsHistoryUseCase)
                .createHistory(
                        7L,
                        new CreateSmsHistoryCommand(
                                null,
                                "안내",
                                "납부 안내",
                                List.of(
                                        new CreateSmsHistoryCommand.Recipient(9L),
                                        new CreateSmsHistoryCommand.Recipient(8L),
                                        new CreateSmsHistoryCommand.Recipient(9L))));
    }

    @Test
    void SMS_잘못된_중첩수신자는_변환전에_검증한다() throws Exception {
        mvc.perform(json(post("/v1/sms-histories"), """
                {"title":"안내","body":"납부 안내","recipients":[null]}
                """)).andExpect(status().isBadRequest());
        mvc.perform(json(post("/v1/sms-histories"), """
                {"title":"안내","body":"납부 안내","recipients":[{}]}
                """)).andExpect(status().isBadRequest());
        verifyNoInteractions(smsHistoryUseCase);
    }

    @Test
    void SMS_템플릿_생성과_부분수정은_다른_Command를_사용한다() throws Exception {
        mvc.perform(json(post("/v1/sms-templates"), "{\"name\":\"안내\",\"body\":\"납부 안내\"}"))
                .andExpect(status().isCreated());
        mvc.perform(json(patch("/v1/sms-templates/3"), "{\"body\":\"변경한 본문\"}")).andExpect(status().isOk());
        verify(smsTemplateUseCase).createTemplate(7L, new CreateSmsTemplateCommand("안내", "납부 안내"));
        verify(smsTemplateUseCase).updateTemplate(7L, 3L, new UpdateSmsTemplateCommand(null, "변경한 본문"));
    }

    @Test
    void 선택_피드백_진입점은_빈객체에서도_null로_전달한다() throws Exception {
        mvc.perform(json(post("/v1/feedbacks/intents"), "{}")).andExpect(status().isNoContent());
        verify(feedbackUseCase).notifyFeedbackIntent(7L, new FeedbackIntentCommand(null));
    }

    private MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder request, String body) {
        // 실제 인증은 기존 인증 테스트가 담당한다. 여기서는 인증 결과와 요청 본문의 경계만 확인한다.
        return request.requestAttr(AuthInterceptor.USER_ID, 7L)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body);
    }
}

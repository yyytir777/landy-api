package com.landy.admin.implementation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import tools.jackson.databind.json.JsonMapper;

import com.landy.admin.application.dto.AdminAlimtalkDispatch;
import com.landy.admin.application.dto.AdminAlimtalkSubmission;
import com.landy.admin.application.dto.AdminSendTestAlimtalkCommand;
import com.landy.admin.application.dto.AdminSendTestAlimtalkResponse;
import com.landy.admin.application.readmodel.AdminAlimtalkProviderSnapshot;
import com.landy.admin.domain.entity.AdminAlimtalkTemplate;
import com.landy.admin.domain.type.AdminAlimtalkStatus;
import com.landy.admin.domain.type.AdminAlimtalkType;
import com.landy.admin.fixture.AdminAlimtalkTemplateFixture;
import com.landy.admin.global.exception.AdminErrorCode;
import com.landy.admin.global.exception.AdminException;
import com.landy.admin.infra.solapi.AdminSolapiAlimtalkSender;

@ExtendWith(MockitoExtension.class)
class AdminAlimtalkTestSenderTest {

    @Mock
    private AdminAlimtalkReader reader;

    @Mock
    private AdminSolapiAlimtalkSender gateway;

    private AdminAlimtalkTestSender sender;
    private AdminAlimtalkTemplate stored;

    @BeforeEach
    void setUp() {
        sender = new AdminAlimtalkTestSender(
                reader,
                gateway,
                new AdminAlimtalkSnapshotCodec(JsonMapper.builder().build()));
        stored = AdminAlimtalkTemplateFixture.template(
                AdminAlimtalkType.OVERDUE, "pf-test", "template", "#{납부액}원", true);
        given(gateway.isConfigured()).willReturn(true);
        given(reader.findTemplate(AdminAlimtalkType.OVERDUE)).willReturn(stored);
    }

    @Test
    void rendersStoredApprovedBasicContentWithoutProviderLookup() {
        given(gateway.submit(any(), any()))
                .willReturn(new AdminAlimtalkSubmission(AdminAlimtalkStatus.SENT, "m-test", "2000"));
        AdminSendTestAlimtalkResponse result = sender.sendTest(command(Map.of("#{납부액}", "350,000")));
        assertThat(result.renderedContent()).isEqualTo("350,000원");
        assertThat(result.renderedTitle()).isNull();
    }

    @Test
    void missingTitleOnlyVariableIsRejectedBeforeSubmission() {
        emphasized();
        assertThatThrownBy(() -> sender.sendTest(command(Map.of("#{납부액}", "350,000"))))
                .isInstanceOfSatisfying(AdminException.class, error -> {
                    assertThat(error.getErrorCode()).isEqualTo(AdminErrorCode.ALIMTALK_TEMPLATE_VARIABLE_MISSING);
                    assertThat(error.getMessage()).isEqualTo("값이 필요한 변수: #{세입자명}, #{계약번호}");
                });
        verify(gateway, never()).submit(any(), any());
    }

    @Test
    void rendersStoredTitleAndActionsWithTheSameValues() {
        emphasized();
        given(gateway.submit(any(), any()))
                .willReturn(new AdminAlimtalkSubmission(AdminAlimtalkStatus.SENT, "m-test", "2000"));
        AdminSendTestAlimtalkResponse result =
                sender.sendTest(command(Map.of("#{납부액}", "350,000", "#{세입자명}", "가온", "#{계약번호}", "fixture-1")));
        assertThat(result.renderedTitle()).isEqualTo("가온님 미납 안내");
        assertThat(result.renderedContent()).isEqualTo("350,000원");
        ArgumentCaptor<AdminAlimtalkDispatch> sent = ArgumentCaptor.forClass(AdminAlimtalkDispatch.class);
        verify(gateway).submit(sent.capture(), any());
        assertThat(sent.getValue().title()).isEqualTo(result.renderedTitle());
        assertThat(sent.getValue().templateOptions())
                .containsEntry(
                        "buttons",
                        List.of(Map.of(
                                "buttonType",
                                "WL",
                                "buttonName",
                                "확인",
                                "linkMo",
                                "https://fixture.invalid/fixture-1")));
    }

    @Test
    void blankValueCountsAsMissing() {
        assertThatThrownBy(() -> sender.sendTest(command(Map.of("#{납부액}", " "))))
                .isInstanceOfSatisfying(
                        AdminException.class,
                        error -> assertThat(error.getErrorCode())
                                .isEqualTo(AdminErrorCode.ALIMTALK_TEMPLATE_VARIABLE_MISSING));
        verify(gateway, never()).submit(any(), any());
    }

    @Test
    void directIdentityChangeCannotSendAnOldSnapshot() {
        stored.updateConfiguration("pf-other", null, null);
        assertThatThrownBy(() -> sender.sendTest(command(Map.of("#{납부액}", "350,000"))))
                .isInstanceOfSatisfying(
                        AdminException.class,
                        error -> assertThat(error.getErrorCode()).isEqualTo(AdminErrorCode.ALIMTALK_UNAVAILABLE));
        verify(gateway, never()).submit(any(), any());
    }

    private void emphasized() {
        AdminAlimtalkTemplateFixture.snapshot(
                stored,
                new AdminAlimtalkProviderSnapshot(
                        1,
                        "pf-test",
                        "template",
                        "APPROVED",
                        "BA",
                        "TEXT",
                        "#{납부액}원",
                        "#{세입자명}님 미납 안내",
                        "미납 알림",
                        null,
                        null,
                        List.of(Map.of(
                                "buttonType", "WL", "buttonName", "확인", "linkMo", "https://fixture.invalid/#{계약번호}")),
                        List.of(),
                        List.of(),
                        null));
    }

    private AdminSendTestAlimtalkCommand command(Map<String, String> variables) {
        return new AdminSendTestAlimtalkCommand(AdminAlimtalkType.OVERDUE, "01099998888", variables);
    }
}

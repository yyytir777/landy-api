package com.landy.core.sms.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import com.landy.core.fixture.SmsTemplateFixture;
import com.landy.core.fixture.UserFixture;
import com.landy.core.sms.domain.entity.SmsTemplate;
import com.landy.core.sms.infra.persistence.SmsTemplateRepository;
import com.landy.core.user.domain.entity.User;
import com.landy.core.user.infra.persistence.UserRepository;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;
import com.landy.usecases.sms.application.dto.CreateSmsTemplateCommand;
import com.landy.usecases.sms.application.dto.SmsTemplateResponse;
import com.landy.usecases.sms.application.dto.UpdateSmsTemplateCommand;

@ExtendWith(MockitoExtension.class)
class SmsTemplateServiceTest {

    @Mock
    private SmsTemplateRepository smsTemplateRepository;

    @Mock
    private UserRepository userRepository;

    private SmsTemplateService smsTemplateService() {
        var reader = new com.landy.core.sms.implementation.SmsTemplateReader(smsTemplateRepository);
        return new SmsTemplateService(
                new com.landy.core.sms.implementation.SmsTemplateWriter(
                        smsTemplateRepository, userRepository, reader, java.time.Clock.systemUTC()),
                reader);
    }

    @Test
    @DisplayName("기본 템플릿을 아직 받은 적 없는 유저는 목록 조회 전에 기본 템플릿을 한 번 저장한다")
    void getTemplatesSeedsDefaultTemplatesOnce() {
        User user = UserFixture.builder().userId(1L).build();
        given(userRepository.findByUserIdAndDeletedAtIsNull(1L)).willReturn(Optional.of(user));
        given(smsTemplateRepository.findAllActiveByUserId(1L)).willReturn(List.of());

        smsTemplateService().getTemplates(1L);

        var order = inOrder(smsTemplateRepository);
        order.verify(smsTemplateRepository).saveAll(any());
        order.verify(smsTemplateRepository).findAllActiveByUserId(1L);
        ArgumentCaptor<List<SmsTemplate>> templatesCaptor = smsTemplatesCaptor();
        verify(smsTemplateRepository).saveAll(templatesCaptor.capture());
        assertThat(templatesCaptor.getValue())
                .hasSize(3)
                .allSatisfy(template -> assertThat(template.getUserId()).isEqualTo(1L));
        assertThat(templatesCaptor.getValue())
                .extracting(SmsTemplate::getName)
                .containsExactly("정전 안내", "단수 안내", "시설 점검 안내");
        assertThat(templatesCaptor.getValue())
                .extracting(SmsTemplate::getBody)
                .containsExactly(
                        "임차인 여러분, 안녕하세요. 건물 내 정전 작업이 예정되어 안내드립니다. 작업 시간 동안 전기 사용이 제한될 수 있어 양해 부탁드립니다.",
                        "임차인 여러분, 안녕하세요. 건물 내 단수 작업이 예정되어 안내드립니다. 작업 시간 동안 수도 사용이 제한될 수 있어 양해 부탁드립니다.",
                        "임차인 여러분, 안녕하세요. 건물 시설 점검이 예정되어 안내드립니다. 점검 중에는 일부 시설 이용이 제한될 수 있습니다.");
        assertThat(user.getSmsTemplateSeededAt()).isNotNull();
    }

    @Test
    @DisplayName("기본 템플릿을 이미 받은 유저는 목록 조회 때 기본 템플릿을 다시 저장하지 않는다")
    void getTemplatesDoesNotSeedAgain() {
        given(userRepository.findByUserIdAndDeletedAtIsNull(1L)).willReturn(Optional.of(seedCompletedUser()));
        given(smsTemplateRepository.findAllActiveByUserId(1L)).willReturn(List.of());

        smsTemplateService().getTemplates(1L);

        verify(smsTemplateRepository, never()).saveAll(any());
    }

    @Test
    @DisplayName("문자 템플릿 생성 시 소유자와 입력값을 저장한다")
    void createTemplateSavesTemplate() {
        given(smsTemplateRepository.save(any(SmsTemplate.class))).willAnswer(invocation -> {
            SmsTemplate template = invocation.getArgument(0);
            ReflectionTestUtils.setField(template, "smsTemplateId", 10L);
            return template;
        });

        SmsTemplateResponse response =
                smsTemplateService().createTemplate(1L, new CreateSmsTemplateCommand("시설 안내", "수도 점검 예정입니다."));

        assertThat(response.smsTemplateId()).isEqualTo(10L);
        assertThat(response.name()).isEqualTo("시설 안내");
        verify(smsTemplateRepository)
                .save(org.mockito.ArgumentMatchers.argThat(
                        template -> template.getUserId().equals(1L)
                                && template.getName().equals("시설 안내")
                                && template.getBody().equals("수도 점검 예정입니다.")));
    }

    @Test
    @DisplayName("문자 템플릿 수정 시 null 필드는 기존 값을 유지한다")
    void updateTemplateSkipsNullFields() {
        SmsTemplate template = template(10L, 1L, "기존 이름", null);
        given(smsTemplateRepository.findBySmsTemplateIdAndDeletedAtIsNull(10L)).willReturn(Optional.of(template));

        SmsTemplateResponse response =
                smsTemplateService().updateTemplate(1L, 10L, new UpdateSmsTemplateCommand(null, "새 본문"));

        assertThat(response.name()).isEqualTo("기존 이름");
        assertThat(response.body()).isEqualTo("새 본문");
    }

    @Test
    @DisplayName("타인 템플릿 수정 시 SMS_TEMPLATE_FORBIDDEN 예외가 발생한다")
    void updateTemplateRejectsOtherUsersTemplate() {
        given(smsTemplateRepository.findBySmsTemplateIdAndDeletedAtIsNull(10L))
                .willReturn(Optional.of(template(10L, 999L, "남의 템플릿", null)));

        assertThatThrownBy(() -> smsTemplateService().updateTemplate(1L, 10L, new UpdateSmsTemplateCommand("수정", null)))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.SMS_TEMPLATE_FORBIDDEN);
    }

    @Test
    @DisplayName("존재하지 않는 템플릿 삭제 시 SMS_TEMPLATE_NOT_FOUND 예외가 발생한다")
    void deleteTemplateRejectsMissingTemplate() {
        given(smsTemplateRepository.findBySmsTemplateIdAndDeletedAtIsNull(10L)).willReturn(Optional.empty());

        assertThatThrownBy(() -> smsTemplateService().deleteTemplate(1L, 10L))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.SMS_TEMPLATE_NOT_FOUND);
    }

    private SmsTemplate template(Long smsTemplateId, Long userId, String name, LocalDateTime lastUsedAt) {
        return SmsTemplateFixture.builder()
                .smsTemplateId(smsTemplateId)
                .userId(userId)
                .name(name)
                .lastUsedAt(lastUsedAt)
                .build();
    }

    @SuppressWarnings("unchecked")
    private ArgumentCaptor<List<SmsTemplate>> smsTemplatesCaptor() {
        return ArgumentCaptor.forClass(List.class);
    }

    private User seedCompletedUser() {
        User user = UserFixture.builder().userId(1L).build();
        user.markSmsTemplateSeeded(LocalDateTime.of(2026, 7, 28, 19, 50));
        return user;
    }
}

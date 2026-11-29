package com.landy.admin.implementation;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

import com.landy.admin.application.dto.AdminAlimtalkDispatch;
import com.landy.admin.application.dto.AdminAlimtalkSubmission;
import com.landy.admin.application.dto.AdminSendTestAlimtalkCommand;
import com.landy.admin.application.dto.AdminSendTestAlimtalkResponse;
import com.landy.admin.application.readmodel.AdminAlimtalkProviderSnapshot;
import com.landy.admin.domain.entity.AdminAlimtalkTemplate;
import com.landy.admin.global.exception.AdminErrorCode;
import com.landy.admin.global.exception.AdminException;
import com.landy.admin.infra.solapi.AdminSolapiAlimtalkSender;

/** 저장한 공급자 승인 원본과 필수 변수를 확인한 뒤 운영자 테스트 알림톡을 제출한다. 외부 호출 동안 트랜잭션을 열지 않는다. */
@Component
@RequiredArgsConstructor
public class AdminAlimtalkTestSender {

    private static final String TEST_CORRELATION_PREFIX = "admin-test-";

    private final AdminAlimtalkReader alimtalkReader;
    private final AdminSolapiAlimtalkSender adminSolapiAlimtalkSender;
    private final AdminAlimtalkSnapshotCodec adminAlimtalkSnapshotCodec;

    /** 현재 승인 템플릿의 필수 변수와 발송 설정을 확인한 뒤 운영자가 지정한 번호로 실제 제출한다. 템플릿 활성화 여부와 무관한 테스트이며 임차인 이력은 만들지 않는다. */
    public AdminSendTestAlimtalkResponse sendTest(AdminSendTestAlimtalkCommand request) {
        if (!adminSolapiAlimtalkSender.isConfigured()) {
            throw AdminException.of(AdminErrorCode.ALIMTALK_UNAVAILABLE);
        }
        AdminAlimtalkTemplate stored = alimtalkReader.findTemplate(request.type());
        if (stored.getPfId().isBlank() || stored.getTemplateId().isBlank()) {
            throw AdminException.of(AdminErrorCode.ALIMTALK_UNAVAILABLE);
        }
        AdminAlimtalkProviderSnapshot snapshot = adminAlimtalkSnapshotCodec
                .read(stored)
                .orElseThrow(() -> AdminException.of(AdminErrorCode.ALIMTALK_UNAVAILABLE, "승인 템플릿을 먼저 동기화해 주세요."));
        if (!"APPROVED".equals(snapshot.status())) {
            throw AdminException.of(AdminErrorCode.INVALID_REQUEST, "승인된 공급자 템플릿만 테스트 발송할 수 있습니다.");
        }
        List<String> missing = missingVariables(snapshot, request.variables());
        if (!missing.isEmpty()) {
            throw AdminException.of(
                    AdminErrorCode.ALIMTALK_TEMPLATE_VARIABLE_MISSING, "값이 필요한 변수: " + String.join(", ", missing));
        }

        String recipientPhone = normalizePhone(request.phone());
        String renderedTitle = snapshot.renderedTitle(request.variables());
        AdminAlimtalkDispatch dispatch = new AdminAlimtalkDispatch(
                recipientPhone,
                stored.getPfId(),
                stored.getTemplateId(),
                request.variables(),
                renderedTitle,
                snapshot.templateOptions(request.variables()));
        String correlationId = TEST_CORRELATION_PREFIX + UUID.randomUUID();
        AdminAlimtalkSubmission submission = adminSolapiAlimtalkSender.submit(dispatch, correlationId);
        String renderedMessage = snapshot.renderedContent(request.variables());
        return AdminSendTestAlimtalkResponse.of(submission, renderedMessage, renderedTitle);
    }

    /** 공급자가 요구하는 하이픈 없는 형태로 바꾼다. 사용자 경로의 알림톡 수신 번호 정규화와 같은 규칙이다. */
    private static String normalizePhone(String phone) {
        return phone == null ? "" : phone.replace("-", "");
    }

    /**
     * 승인 템플릿이 요구하는데 값이 없는 변수들이다. 비어 있어야 보낼 수 있다.
     *
     * <p>키가 있는지가 아니라 <b>값이 있는지</b>를 본다. 키만 보면 빈 문자열이 그대로 유료 발송돼
     * "101호 홍길동님, 원이 밀렸습니다" 같은 문장이 세입자에게 나가고, null 값은 검증을 통과한 뒤
     * 훨씬 뒤에서 NPE로 터져 422가 아니라 500이 된다.
     */
    private static List<String> missingVariables(
            AdminAlimtalkProviderSnapshot snapshot, Map<String, String> variables) {
        return snapshot.variableNames().stream()
                .filter(name -> {
                    String value = variables.get(name);
                    return value == null || value.isBlank();
                })
                .toList();
    }
}

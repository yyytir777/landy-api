package com.landy.admin.application;

import java.time.LocalDate;
import java.util.List;

import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.admin.application.dto.AdminAlimtalkListResponse;
import com.landy.admin.application.dto.AdminAlimtalkRemoteTemplateResponse;
import com.landy.admin.application.dto.AdminAlimtalkSearchCriteria;
import com.landy.admin.application.dto.AdminAlimtalkSummary;
import com.landy.admin.application.dto.AdminAlimtalkTemplateListResponse;
import com.landy.admin.application.dto.AdminAlimtalkTemplateSummary;
import com.landy.admin.application.dto.AdminResolveAlimtalkCommand;
import com.landy.admin.application.dto.AdminSendTestAlimtalkCommand;
import com.landy.admin.application.dto.AdminSendTestAlimtalkResponse;
import com.landy.admin.application.dto.AdminUpdateAlimtalkTemplateCommand;
import com.landy.admin.domain.entity.AdminAlimtalkTemplate;
import com.landy.admin.domain.type.AdminAlimtalkStatus;
import com.landy.admin.domain.type.AdminAlimtalkTrigger;
import com.landy.admin.domain.type.AdminAlimtalkType;
import com.landy.admin.implementation.AdminAlimtalkReader;
import com.landy.admin.implementation.AdminAlimtalkRemoteTemplateReader;
import com.landy.admin.implementation.AdminAlimtalkResolutionManager;
import com.landy.admin.implementation.AdminAlimtalkTemplateManager;
import com.landy.admin.implementation.AdminAlimtalkTestSender;

/**
 * 알림톡 채널·템플릿 설정과 발송 이력을 운영자에게 제공한다.
 *
 * <p>설정 변경은 다음 발송부터 곧바로 적용된다. 발송 경로가 매번 현재 값을 읽으므로 재배포나 재시작을 기다리지 않고,
 * 같은 값이 실제 발송과 임대인 미리보기에 함께 반영된다.
 *
 * <p>이력 조회의 축은 "무엇을 보냈는가"(type)와 "무엇 때문에 보냈는가"(triggerSource)를 분리한다. 지금은 둘이
 * 1:1이지만 자동·수동 구분을 유형에서 유추하면 발송 경로가 늘어나는 순간 어긋난다.
 *
 * <p>트랜잭션은 DB만 다루는 메서드에 둔다. 외부 템플릿 조회·테스트 발송은 컨트롤러에서 트랜잭션 없이 호출하며,
 * 공급자 응답을 기다리는 동안 DB 커넥션을 점유하지 않는다.
 */
@Service
@RequiredArgsConstructor
public class AdminAlimtalkService {

    private final AdminAlimtalkReader adminAlimtalkReader;
    private final AdminAlimtalkTemplateManager adminAlimtalkTemplateManager;
    private final AdminAlimtalkRemoteTemplateReader adminAlimtalkRemoteTemplateReader;
    private final AdminAlimtalkTestSender adminAlimtalkTestSender;
    private final AdminAlimtalkResolutionManager adminAlimtalkResolutionManager;

    /** 운영자가 발송 설정을 비교할 수 있도록 삭제되지 않은 템플릿을 유형 순서로 제공한다. */
    @Transactional(readOnly = true)
    public AdminAlimtalkTemplateListResponse getTemplates() {
        List<AdminAlimtalkTemplate> templates = adminAlimtalkReader.templates();
        List<AdminAlimtalkTemplateSummary> templateSummaries =
                templates.stream().map(adminAlimtalkTemplateManager::summary).toList();
        return AdminAlimtalkTemplateListResponse.from(templateSummaries);
    }

    /** 생략한 값은 유지한다. 채널만 바꾸려고 승인 본문을 다시 붙여넣게 만들지 않는다. */
    public AdminAlimtalkTemplateSummary updateTemplate(
            AdminAlimtalkType type, AdminUpdateAlimtalkTemplateCommand command) {
        return adminAlimtalkTemplateManager.update(type, command);
    }

    public AdminAlimtalkTemplateSummary syncTemplate(AdminAlimtalkType type) {
        return adminAlimtalkTemplateManager.sync(type);
    }

    /**
     * 공급자에 등록된 승인 템플릿 원본을 조회한다. 보관한 사본이 아니라 원본이어야 테스트 발송에 채울 변수 이름과
     * 위치를 알 수 있고, 사본이 어긋났는지도 확인할 수 있다.
     */
    public AdminAlimtalkRemoteTemplateResponse getRemoteTemplate(AdminAlimtalkType type) {
        return adminAlimtalkRemoteTemplateReader.getRemoteTemplate(type);
    }

    /**
     * 운영자가 입력한 번호와 변수값으로 실제 발송을 시도한다. 사용자 발송과 같은 승인 저장본과 변수 목록을 쓰며, 원격
     * 원본을 가져오지 않으므로 원본 변경을 반영하려면 먼저 명시 동기화한다. 켜기 전에 문구를 확인하는 기능이라 켜짐
     * 여부는 보지 않는다. 실제로 과금되지만 수신자가 세입자가 아니라서 세입자 발송 이력에는 남지 않는다.
     */
    public AdminSendTestAlimtalkResponse sendTest(AdminSendTestAlimtalkCommand command) {
        return adminAlimtalkTestSender.sendTest(command);
    }

    /** 사용자·임차인·발송 원인별로 이력을 좁혀 각 알림톡의 최신 발송 상태를 확인하게 한다. */
    @Transactional(readOnly = true)
    public AdminAlimtalkListResponse getAlimtalks(
            Long userId,
            Long tenantId,
            AdminAlimtalkType type,
            AdminAlimtalkTrigger triggerSource,
            AdminAlimtalkStatus status,
            LocalDate from,
            LocalDate to,
            Pageable pageable) {
        return adminAlimtalkReader.getAlimtalks(userId, tenantId, type, triggerSource, status, from, to, pageable);
    }

    /**
     * 비동기 리스너가 제출 전에 멈춘 READY나 제출 뒤 결과를 받지 못한 PENDING을 운영자가 종결한다. READY는 제출한 적이
     * 없어 FAILED로만 닫고, PENDING은 공급자 콘솔에서 확인한 결과로 닫는다. 어느 쪽도 재전송하지 않으며 같은 날짜의
     * 재요청 가능 여부에도 영향을 주지 않는다. 대상은 그 이력의 가장 최근 시도로, 목록 화면에 보이는 상태와 같은
     * 행이다.
     */
    @Transactional
    public AdminAlimtalkSummary resolveUnfinished(Long alimtalkId, AdminResolveAlimtalkCommand command) {
        return adminAlimtalkResolutionManager.resolveUnfinished(alimtalkId, command);
    }

    @Transactional(readOnly = true)
    public AdminAlimtalkListResponse getAlimtalks(
            Long userId,
            Long tenantId,
            AdminAlimtalkType type,
            AdminAlimtalkTrigger triggerSource,
            AdminAlimtalkStatus status,
            LocalDate from,
            LocalDate to,
            AdminAlimtalkSearchCriteria search,
            Pageable pageable) {
        if (search.isEmpty()) return getAlimtalks(userId, tenantId, type, triggerSource, status, from, to, pageable);
        return adminAlimtalkReader.getAlimtalks(
                userId, tenantId, type, triggerSource, status, from, to, search, pageable);
    }
}

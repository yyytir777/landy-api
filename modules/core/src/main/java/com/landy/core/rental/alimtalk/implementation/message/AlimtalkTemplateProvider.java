package com.landy.core.rental.alimtalk.implementation.message;

import java.util.Optional;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.core.rental.alimtalk.application.message.AlimtalkTemplateView;
import com.landy.core.rental.alimtalk.domain.entity.AlimtalkTemplate;
import com.landy.core.rental.alimtalk.domain.type.AlimtalkType;
import com.landy.core.rental.alimtalk.infra.persistence.AlimtalkTemplateRepository;

/**
 * 발송 직전에 현재 설정과 관리자가 동기화한 승인 스냅샷을 읽는다. 외부 공급자는 조회하지 않는다.
 *
 * <p>캐시하지 않는다. 어드민이 바꾼 값이 다음 발송부터 바로 적용돼야 하는데, 캐시를 두면 "언제부터 반영되는가"가
 * 불투명해지고 인스턴스마다 다른 문구가 나갈 수 있다. 종류당 한 행이라 읽기 비용도 무시할 수 있다.
 *
 * <p>호출자는 발송 한 건이 아니라 처리 단위마다 한 번 읽어 그 값을 재사용한다. 배치가 세입자마다 다시 읽으면
 * 같은 실행 안에서도 문구가 갈릴 수 있다.
 */
@Component
@Transactional(readOnly = true)
@RequiredArgsConstructor
public class AlimtalkTemplateProvider {

    private final AlimtalkTemplateRepository alimtalkTemplateRepository;
    private final ApprovedAlimtalkSnapshotCodec snapshotCodec;

    /** 미동기·식별자 불일치·미승인·미지원 스냅샷은 이전 body로 보완하지 않고 비운다. */
    public Optional<AlimtalkTemplateView> findSendable(AlimtalkType type) {
        Optional<AlimtalkTemplate> currentTemplate = alimtalkTemplateRepository.findByTypeAndDeletedAtIsNull(type);
        return currentTemplate
                .filter(AlimtalkTemplate::isSendable)
                .flatMap(template -> snapshotCodec.findSendable(
                        template.getProviderSnapshot(), template.getPfId(), template.getTemplateId()))
                .map(com.landy.core.rental.alimtalk.application.message.ApprovedAlimtalkSnapshot::toView);
    }
}

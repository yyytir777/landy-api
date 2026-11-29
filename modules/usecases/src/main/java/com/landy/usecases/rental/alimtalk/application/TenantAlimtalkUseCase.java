package com.landy.usecases.rental.alimtalk.application;

import com.landy.usecases.rental.alimtalk.application.dto.AlimtalkPreviewResponse;
import com.landy.usecases.rental.alimtalk.application.dto.SendOverdueAlimtalkCommand;
import com.landy.usecases.rental.alimtalk.application.dto.SendOverdueAlimtalkResponse;
import com.landy.usecases.rental.alimtalk.application.dto.TenantDueAlimtalkBulkResponse;
import com.landy.usecases.rental.alimtalk.application.dto.TenantDueAlimtalkCommand;
import com.landy.usecases.rental.alimtalk.application.dto.TenantDueAlimtalkResponse;
import com.landy.usecases.rental.alimtalk.application.type.ExternalAlimtalkType;

/** 본인 임차인 알림톡의 미리보기·발송 요청과 납부일 수신 설정을 제공하는 공개 계약이다. */
public interface TenantAlimtalkUseCase {

    /** 임대인에게 발송 가능 여부와 실제 안내 문구를 미리 보여 준다. 미리보기에서는 발송 이력이나 outbox를 만들지 않는다. */
    AlimtalkPreviewResponse preview(Long userId, Long tenantId, ExternalAlimtalkType type);

    /** 임대인이 확인한 미납 안내를 발송 요청으로 저장한다. 실제 외부 발송은 요청 트랜잭션이 커밋된 뒤 이벤트 경로에서 수행한다. */
    SendOverdueAlimtalkResponse sendOverdue(Long userId, Long tenantId, SendOverdueAlimtalkCommand command);

    /** 본인 소유 임차인의 납부일 알림톡 수신 설정을 변경한다. 실제 발송 자격 판단은 발송 시점의 작업에 맡긴다. */
    TenantDueAlimtalkResponse updateDueAlimtalk(Long userId, Long tenantId, TenantDueAlimtalkCommand command);

    /** 현재 등록된 사용자 소유 임차인들의 납부일 알림톡 설정을 한 트랜잭션에서 변경하고 실제 변경 건수를 돌려준다. */
    TenantDueAlimtalkBulkResponse updateAllDueAlimtalk(Long userId, TenantDueAlimtalkCommand command);
}

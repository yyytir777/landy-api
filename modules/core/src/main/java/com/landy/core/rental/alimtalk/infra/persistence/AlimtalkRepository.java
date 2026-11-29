package com.landy.core.rental.alimtalk.infra.persistence;

import java.time.LocalDate;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import com.landy.core.rental.alimtalk.domain.entity.Alimtalk;
import com.landy.core.rental.alimtalk.domain.type.AlimtalkRecipientType;
import com.landy.core.rental.alimtalk.domain.type.AlimtalkType;

@Repository
public interface AlimtalkRepository extends JpaRepository<Alimtalk, Long> {

    /** 미리보기가 내려주는 최근 발송 1건이다. 배치가 보낸 납부일 알림톡의 실패를 임대인이 알 수 있는 경로다. */
    Optional<Alimtalk> findFirstByRecipientTypeAndRecipientIdAndDeletedAtIsNullOrderByCreatedAtDesc(
            AlimtalkRecipientType recipientType, Long recipientId);

    /**
     * 한 수신자에게 같은 종류를 그날 이미 보내기로 했는지다.
     *
     * <p>회차는 조건에 넣지 않는다. 넣으면 발송 뒤 그 회차가 완납돼 가장 오래된 미정산이 다음 달로 옮겨갔을 때
     * 같은 날 두 번째 고지서가 나간다. 제출 결과는 보지 않는다. 공급자가 거절한 건도 그날 처리한 것으로 본다.
     */
    boolean existsByRecipientTypeAndRecipientIdAndTypeAndTargetDateAndDeletedAtIsNull(
            AlimtalkRecipientType recipientType, Long recipientId, AlimtalkType type, LocalDate targetDate);
}

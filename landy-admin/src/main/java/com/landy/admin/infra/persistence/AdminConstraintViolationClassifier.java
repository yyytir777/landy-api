package com.landy.admin.infra.persistence;

import java.util.Locale;

import org.hibernate.exception.ConstraintViolationException;
import org.springframework.stereotype.Component;

/**
 * Spring·Hibernate 예외 체인에서 DB 제약 이름을 찾아 관리자 쓰기의 제약 위반을 업무 오류로 바꿀지 판정한다.
 *
 * <p>Hibernate가 제약 이름을 채우면 그 이름으로, 아니면 원인 메시지에 이름이 들어 있는지로 판정한다. 사용자 경로와 같은 판정이어야
 * 같은 경합이 같은 오류(409 등)로 응답된다.
 */
@Component
public class AdminConstraintViolationClassifier {

    public boolean matches(Throwable throwable, String constraintName) {
        if (throwable == null || constraintName == null || constraintName.isBlank()) {
            return false;
        }
        String normalizedConstraintName = constraintName.toLowerCase(Locale.ROOT);
        Throwable current = throwable;
        while (current != null) {
            if (current instanceof ConstraintViolationException violation
                    && constraintName.equalsIgnoreCase(violation.getConstraintName())) {
                return true;
            }
            String message = current.getMessage();
            if (message != null && message.toLowerCase(Locale.ROOT).contains(normalizedConstraintName)) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }
}

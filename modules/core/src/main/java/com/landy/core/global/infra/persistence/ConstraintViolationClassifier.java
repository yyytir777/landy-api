package com.landy.core.global.infra.persistence;

import java.util.Locale;

import org.hibernate.exception.ConstraintViolationException;
import org.springframework.stereotype.Component;

/**
 * Spring/Hibernate 예외 체인에서 DB constraint 이름을 분류한다.
 */
@Component
public class ConstraintViolationClassifier {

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

package com.landy.core.rental.payment.application.calculation;

import java.util.List;

public record OutstandingCalculation(List<OutstandingInstallment> installments) {

    public OutstandingCalculation {
        installments = List.copyOf(installments);
    }
}
